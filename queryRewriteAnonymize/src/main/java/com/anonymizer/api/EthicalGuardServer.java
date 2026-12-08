package com.anonymizer.api;

import com.anonymizer.cache.InMemorySpecCache;
import com.anonymizer.executor.AnonymizationExecutor;
import com.anonymizer.middleware.calcite.CalciteQueryMiddleware;
import com.anonymizer.model.AnonymizationExecutionResult;
import com.anonymizer.spi.TechniqueEvaluation;
import com.anonymizer.technique.kanonymity.*;
import io.javalin.Javalin;
import org.apache.calcite.sql.type.SqlTypeName;

import java.sql.*;
import java.util.*;

public class EthicalGuardServer {

    // Request DTOs
    public static class ExecuteRequest {
        public String sql;
        public int k = 3;
        public double maxSuppressionRatio = 0.20;
        public List<QiRuleDto> qiRules = new ArrayList<>();
    }

    public static class QiRuleDto {
        public String columnName;
        public String strategy; // RANGE_BUCKETS, PREFIX_MASK, SUPPRESS
        public List<Double> bounds;
        public List<String> labels;
        public Integer prefixLength;
        public Integer minPrefixLength;
        public String maskSuffix;
    }

    public static void main(String[] args) throws Exception {
        String dbPath = System.getenv().getOrDefault("SQLITE_DB_PATH", "/data/hospital.db");
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8003"));

        CalciteQueryMiddleware middleware = loadMiddlewareFromSqlite(dbPath);

        AnonymizationExecutor executor = AnonymizationExecutor.builder()
                .middleware(middleware)
                .registerTechnique(new KAnonymityTechnique(new DeterministicCoarseningAgent()))
                .registerRewriter(new CalciteKAnonymityRewriter())
                .specCache(new InMemorySpecCache())
                .maxRefinementSteps(3)
                .maxLoopDurationMs(10_000L)
                .enableShapeCache(true)
                .build();

        Javalin app = Javalin.create().start(port);

        app.get("/health", ctx -> ctx.json(Map.of(
                "status", "ok",
                "service", "ethical-guard",
                "dbPath", dbPath
        )));

        app.post("/execute", ctx -> {
            ExecuteRequest req = ctx.bodyAsClass(ExecuteRequest.class);
            if (req.sql == null || req.sql.isBlank()) {
                ctx.status(400).json(Map.of("error", "Field 'sql' is required"));
                return;
            }

            KAnonymitySpec.Builder specBuilder = new KAnonymitySpec.Builder()
                    .k(req.k)
                    .maxSuppressionRatio(req.maxSuppressionRatio);

            for (QiRuleDto ruleDto : req.qiRules) {
                QiStrategy strategy = QiStrategy.valueOf(ruleDto.strategy.toUpperCase(Locale.ROOT));
                QiRule.Builder rb = new QiRule.Builder()
                        .columnName(ruleDto.columnName.toUpperCase(Locale.ROOT))
                        .strategy(strategy);

                if (ruleDto.bounds != null) rb.bounds(ruleDto.bounds);
                if (ruleDto.labels != null) rb.labels(ruleDto.labels);
                if (ruleDto.prefixLength != null) rb.prefixLength(ruleDto.prefixLength);
                if (ruleDto.minPrefixLength != null) rb.minPrefixLength(ruleDto.minPrefixLength);
                if (ruleDto.maskSuffix != null) rb.maskSuffix(ruleDto.maskSuffix);

                specBuilder.addQiRule(rb.build());
            }

            AnonymizationExecutionResult<KAnonymitySpec, TechniqueEvaluation> result =
                    executor.execute(req.sql, specBuilder.build());

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("rewrittenSql", result.rewrittenSql());
            response.put("resultRows", result.resultRows());
            response.put("cacheHit", result.cacheHit());
            response.put("agentInvoked", result.agentInvoked());
            response.put("stepsExecuted", result.stepsExecuted());
            response.put("budgetExceeded", result.budgetExceeded());
            response.put("totalDurationMs", result.totalDurationMs());

            ctx.json(response);
        });

        app.exception(Exception.class, (e, ctx) -> {
            ctx.status(500).json(Map.of("error", e.getMessage() != null ? e.getMessage() : e.toString()));
        });
    }

    private static CalciteQueryMiddleware loadMiddlewareFromSqlite(String dbPath) throws SQLException {
        CalciteQueryMiddleware.Builder builder = CalciteQueryMiddleware.builder().schemaVersion("v1");

        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath)) {
            DatabaseMetaData meta = conn.getMetaData();
            try (ResultSet tables = meta.getTables(null, null, "%", new String[]{"TABLE"})) {
                while (tables.next()) {
                    String rawTableName = tables.getString("TABLE_NAME");
                    if (rawTableName.startsWith("sqlite_")) continue;

                    List<String> colNames = new ArrayList<>();
                    List<SqlTypeName> colTypes = new ArrayList<>();
                    List<Object[]> rows = new ArrayList<>();

                    try (Statement stmt = conn.createStatement();
                         ResultSet rs = stmt.executeQuery("SELECT * FROM \"" + rawTableName + "\"")) {
                        ResultSetMetaData rsMeta = rs.getMetaData();
                        int colCount = rsMeta.getColumnCount();
                        for (int i = 1; i <= colCount; i++) {
                            colNames.add(rsMeta.getColumnName(i).toUpperCase(Locale.ROOT));
                            colTypes.add(mapJdbcType(rsMeta.getColumnType(i)));
                        }
                        while (rs.next()) {
                            Object[] row = new Object[colCount];
                            for (int i = 1; i <= colCount; i++) {
                                row[i - 1] = rs.getObject(i);
                            }
                            rows.add(row);
                        }
                    }

                    builder.addTable(rawTableName.toUpperCase(Locale.ROOT), colNames, colTypes, rows);
                }
            }
        }
        return builder.build();
    }

    private static SqlTypeName mapJdbcType(int jdbcType) {
        return switch (jdbcType) {
            case Types.INTEGER, Types.SMALLINT, Types.TINYINT -> SqlTypeName.INTEGER;
            case Types.BIGINT -> SqlTypeName.BIGINT;
            case Types.REAL, Types.FLOAT, Types.DOUBLE, Types.NUMERIC, Types.DECIMAL -> SqlTypeName.DOUBLE;
            default -> SqlTypeName.VARCHAR;
        };
    }
}