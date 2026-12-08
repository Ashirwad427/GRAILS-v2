package com.anonymizer.middleware.calcite;

import org.apache.calcite.config.CalciteConnectionConfigImpl;
import org.apache.calcite.jdbc.CalciteSchema;
import org.apache.calcite.plan.RelOptCluster;
import org.apache.calcite.plan.RelOptPlanner;
import org.apache.calcite.plan.hep.HepPlanner;
import org.apache.calcite.plan.hep.HepProgramBuilder;
import org.apache.calcite.prepare.CalciteCatalogReader;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.RelRoot;
import org.apache.calcite.rel.rel2sql.RelToSqlConverter;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.rel.type.RelDataTypeSystem;
import org.apache.calcite.rex.RexBuilder;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.sql.SqlDialect;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.dialect.CalciteSqlDialect;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.parser.SqlParseException;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.type.SqlTypeFactoryImpl;
import org.apache.calcite.sql.validate.SqlValidator;
import org.apache.calcite.sql.validate.SqlValidatorUtil;
import org.apache.calcite.sql2rel.SqlToRelConverter;
import org.apache.calcite.sql2rel.StandardConvertletTable;
import org.apache.calcite.tools.FrameworkConfig;
import org.apache.calcite.tools.RelBuilder;

import java.util.Collections;
import java.util.Objects;
import java.util.Properties;

/**
 * Shared Apache Calcite parsing, validation, relational conversion, and SQL
 * rendering capability exposed by {@link CalciteQueryMiddleware}.
 *
 * <p>Any Calcite-based {@link com.anonymizer.spi.TechniqueRewriter} can
 * retrieve this context via {@code middleware.capability(CalciteRewriteContext.class)}.</p>
 */
public final class CalciteRewriteContext {

    private final FrameworkConfig frameworkConfig;
    private final SqlDialect sqlDialect;

    public CalciteRewriteContext(FrameworkConfig frameworkConfig, SqlDialect sqlDialect) {
        this.frameworkConfig = Objects.requireNonNull(frameworkConfig, "frameworkConfig");
        this.sqlDialect = sqlDialect != null ? sqlDialect : CalciteSqlDialect.DEFAULT;
    }

    public FrameworkConfig frameworkConfig() {
        return frameworkConfig;
    }

    public SqlDialect sqlDialect() {
        return sqlDialect;
    }

    public RelBuilder newRelBuilder() {
        return RelBuilder.create(frameworkConfig);
    }

    public SqlNode parseQuery(String sql) {
        Objects.requireNonNull(sql, "sql");
        try {
            SqlParser parser = SqlParser.create(sql, frameworkConfig.getParserConfig());
            return parser.parseQuery();
        } catch (SqlParseException e) {
            throw new IllegalArgumentException("Failed to parse SQL: " + e.getMessage(), e);
        }
    }

    public RelNode sqlToRelNode(String sql) {
        return sqlToRelNode(parseQuery(sql));
    }

    /**
     * Converts a parsed {@link SqlNode} to a validated {@link RelNode} tree,
     * expanding {@code SELECT *} and subqueries.
     */
    public RelNode sqlToRelNode(SqlNode parsed) {
        Objects.requireNonNull(parsed, "parsed");
        SchemaPlus defaultSchema = frameworkConfig.getDefaultSchema();

        CalciteSchema calciteSchema = CalciteSchema.from(defaultSchema);
        CalciteConnectionConfigImpl connectionConfig =
                new CalciteConnectionConfigImpl(new Properties());

        RelDataTypeFactory typeFactory = new SqlTypeFactoryImpl(RelDataTypeSystem.DEFAULT);

        CalciteCatalogReader catalogReader = new CalciteCatalogReader(
                calciteSchema,
                Collections.singletonList(""),
                typeFactory,
                connectionConfig);

        SqlValidator.Config validatorConfig = SqlValidator.Config.DEFAULT
                .withIdentifierExpansion(true);

        SqlValidator validator = SqlValidatorUtil.newValidator(
                SqlStdOperatorTable.instance(),
                catalogReader,
                typeFactory,
                validatorConfig);

        SqlNode validated = validator.validate(parsed);

        RelOptPlanner planner = new HepPlanner(new HepProgramBuilder().build());
        RexBuilder rexBuilder = new RexBuilder(typeFactory);
        RelOptCluster cluster = RelOptCluster.create(planner, rexBuilder);

        SqlToRelConverter.Config converterConfig = SqlToRelConverter.config()
                .withExpand(true)
                .withTrimUnusedFields(false);

        SqlToRelConverter sqlToRelConverter = new SqlToRelConverter(
                null,
                validator,
                catalogReader,
                cluster,
                StandardConvertletTable.INSTANCE,
                converterConfig);

        RelRoot relRoot = sqlToRelConverter.convertQuery(validated, false, true);
        return relRoot.rel;
    }

    public String relToSql(RelNode relNode) {
        Objects.requireNonNull(relNode, "relNode");
        RelToSqlConverter converter = new RelToSqlConverter(sqlDialect);
        SqlNode sqlResult = converter.visitRoot(relNode).asStatement();
        return sqlResult.toSqlString(sqlDialect).getSql();
    }
}
