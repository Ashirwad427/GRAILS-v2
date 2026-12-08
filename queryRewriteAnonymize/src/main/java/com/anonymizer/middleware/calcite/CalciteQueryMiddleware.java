package com.anonymizer.middleware.calcite;

import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.spi.QueryMiddleware;
import com.anonymizer.spi.SchemaCatalog;

import org.apache.calcite.jdbc.CalciteConnection;
import org.apache.calcite.plan.RelOptTable;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.RelVisitor;
import org.apache.calcite.rel.core.TableScan;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.sql.SqlDialect;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.FrameworkConfig;
import org.apache.calcite.tools.Frameworks;

import java.sql.*;
import java.util.*;

/**
 * Apache Calcite implementation of {@link QueryMiddleware}.
 *
 * <p>Can be constructed either from in-memory {@link CalciteInMemoryTable}s
 * (ideal for embedded execution and testing) or from an external JDBC
 * {@link Connection} and {@link FrameworkConfig}.</p>
 */
public class CalciteQueryMiddleware implements QueryMiddleware, AutoCloseable {

    public static final String ID = "calcite";

    private final Connection connection;
    private final CalciteRewriteContext rewriteContext;
    private final SchemaCatalog schemaCatalog;

    private CalciteQueryMiddleware(
            Connection connection,
            CalciteRewriteContext rewriteContext,
            SchemaCatalog schemaCatalog) {
        this.connection = Objects.requireNonNull(connection, "connection");
        this.rewriteContext = Objects.requireNonNull(rewriteContext, "rewriteContext");
        this.schemaCatalog = schemaCatalog;
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public QueryAnalysis analyze(String sql) {
        Objects.requireNonNull(sql, "sql");
        RelNode rel = rewriteContext.sqlToRelNode(sql);

        List<String> outputColumns = new ArrayList<>();
        Map<String, String> outputColumnTypes = new LinkedHashMap<>();
        for (RelDataTypeField field : rel.getRowType().getFieldList()) {
            outputColumns.add(field.getName());
            outputColumnTypes.put(
                    field.getName().toUpperCase(Locale.ROOT),
                    field.getType().getSqlTypeName().getName());
        }

        Set<String> referencedTables = new LinkedHashSet<>();
        new RelVisitor() {
            @Override
            public void visit(RelNode node, int ordinal, RelNode parent) {
                if (node instanceof TableScan scan) {
                    RelOptTable table = scan.getTable();
                    List<String> qName = table.getQualifiedName();
                    if (!qName.isEmpty()) {
                        referencedTables.add(qName.get(qName.size() - 1));
                    }
                }
                super.visit(node, ordinal, parent);
            }
        }.go(rel);

        return new QueryAnalysis(
                outputColumns,
                outputColumnTypes,
                referencedTables,
                QueryAnalysis.computeDefaultShapeHash(sql));
    }

    @Override
    public List<Map<String, Object>> executeQuery(String sql) {
        Objects.requireNonNull(sql, "sql");
        List<Map<String, Object>> results = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();
            int colCount = meta.getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= colCount; i++) {
                    row.put(meta.getColumnLabel(i), rs.getObject(i));
                }
                results.add(row);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Query execution failed: " + sql + " -> " + e.getMessage(), e);
        }
        return results;
    }

    @Override
    public long countRows(String sql) {
        Objects.requireNonNull(sql, "sql");
        String trimmed = sql.trim();
        if (trimmed.endsWith(";")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        String countSql = "SELECT COUNT(*) AS total_count FROM (" + trimmed + ")";
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(countSql)) {
            if (rs.next()) {
                return rs.getLong(1);
            }
            return 0L;
        } catch (SQLException e) {
            throw new RuntimeException("Row count failed: " + countSql + " -> " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<SchemaCatalog> schemaCatalog() {
        return Optional.ofNullable(schemaCatalog);
    }

    @Override
    public <C> Optional<C> capability(Class<C> capabilityType) {
        if (capabilityType.isInstance(rewriteContext)) {
            return Optional.of(capabilityType.cast(rewriteContext));
        }
        return Optional.empty();
    }

    @Override
    public void close() throws SQLException {
        connection.close();
    }

    public static final class Builder {
        private final Map<String, CalciteInMemoryTable> inMemoryTables = new LinkedHashMap<>();
        private Connection connection;
        private FrameworkConfig frameworkConfig;
        private SqlDialect sqlDialect = CalciteSqlDialect.DEFAULT;
        private SchemaCatalog schemaCatalog;
        private String schemaVersion = "v1";

        public Builder addTable(
                String tableName,
                List<String> columnNames,
                List<SqlTypeName> columnTypes,
                List<Object[]> rows) {
            Objects.requireNonNull(tableName, "tableName");
            inMemoryTables.put(tableName, new CalciteInMemoryTable(columnNames, columnTypes, rows));
            return this;
        }

        public Builder addTable(String tableName, CalciteInMemoryTable table) {
            Objects.requireNonNull(tableName, "tableName");
            Objects.requireNonNull(table, "table");
            inMemoryTables.put(tableName, table);
            return this;
        }

        public Builder connection(Connection connection) {
            this.connection = connection;
            return this;
        }

        public Builder frameworkConfig(FrameworkConfig frameworkConfig) {
            this.frameworkConfig = frameworkConfig;
            return this;
        }

        public Builder sqlDialect(SqlDialect sqlDialect) {
            this.sqlDialect = sqlDialect;
            return this;
        }

        public Builder schemaCatalog(SchemaCatalog schemaCatalog) {
            this.schemaCatalog = schemaCatalog;
            return this;
        }

        public Builder schemaVersion(String schemaVersion) {
            this.schemaVersion = Objects.requireNonNull(schemaVersion, "schemaVersion");
            return this;
        }

        public CalciteQueryMiddleware build() {
            if (connection == null) {
                if (inMemoryTables.isEmpty() && frameworkConfig == null) {
                    throw new IllegalStateException(
                            "Either addTable(...) or connection(...) + frameworkConfig(...) must be provided");
                }
                try {
                    connection = DriverManager.getConnection("jdbc:calcite:");
                    CalciteConnection calciteConn = connection.unwrap(CalciteConnection.class);
                    SchemaPlus jdbcRoot = calciteConn.getRootSchema();
                    for (Map.Entry<String, CalciteInMemoryTable> entry : inMemoryTables.entrySet()) {
                        jdbcRoot.add(entry.getKey(), entry.getValue());
                    }
                } catch (SQLException e) {
                    throw new RuntimeException(
                            "Failed to initialize Calcite in-memory database: " + e.getMessage(), e);
                }
            }

            if (frameworkConfig == null) {
                SchemaPlus rewriterRoot = Frameworks.createRootSchema(true);
                for (Map.Entry<String, CalciteInMemoryTable> entry : inMemoryTables.entrySet()) {
                    rewriterRoot.add(entry.getKey(), entry.getValue());
                }
                frameworkConfig = Frameworks.newConfigBuilder()
                        .defaultSchema(rewriterRoot)
                        .parserConfig(SqlParser.config())
                        .build();
            }

            if (schemaCatalog == null && !inMemoryTables.isEmpty()) {
                schemaCatalog = new InMemorySchemaCatalog(inMemoryTables, schemaVersion);
            }

            CalciteRewriteContext ctx = new CalciteRewriteContext(frameworkConfig, sqlDialect);
            return new CalciteQueryMiddleware(connection, ctx, schemaCatalog);
        }
    }

    private static final class InMemorySchemaCatalog implements SchemaCatalog {
        private final Map<String, Map<String, String>> schemasByTable = new HashMap<>();
        private final String schemaVersion;

        InMemorySchemaCatalog(Map<String, CalciteInMemoryTable> tables, String schemaVersion) {
            this.schemaVersion = schemaVersion;
            for (Map.Entry<String, CalciteInMemoryTable> entry : tables.entrySet()) {
                CalciteInMemoryTable table = entry.getValue();
                Map<String, String> cols = new LinkedHashMap<>();
                for (int i = 0; i < table.getColumnNames().size(); i++) {
                    cols.put(
                            table.getColumnNames().get(i).toUpperCase(Locale.ROOT),
                            table.getColumnTypes().get(i).getName());
                }
                schemasByTable.put(entry.getKey().toUpperCase(Locale.ROOT), Collections.unmodifiableMap(cols));
            }
        }

        @Override
        public Set<String> getColumnNames(String schemaName, String tableName) {
            return getTableSchema(schemaName, tableName).keySet();
        }

        @Override
        public String getColumnType(String schemaName, String tableName, String columnName) {
            if (columnName == null) return null;
            return getTableSchema(schemaName, tableName).get(columnName.toUpperCase(Locale.ROOT));
        }

        @Override
        public Map<String, String> getTableSchema(String schemaName, String tableName) {
            if (tableName == null) return Map.of();
            return schemasByTable.getOrDefault(tableName.toUpperCase(Locale.ROOT), Map.of());
        }

        @Override
        public String getSchemaVersion() {
            return schemaVersion;
        }
    }
}
