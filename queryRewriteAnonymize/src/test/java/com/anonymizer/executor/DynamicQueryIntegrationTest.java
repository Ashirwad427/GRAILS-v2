package com.anonymizer.executor;

import com.anonymizer.cache.InMemorySpecCache;
import com.anonymizer.middleware.calcite.CalciteQueryMiddleware;
import com.anonymizer.model.AnonymizationExecutionResult;
import com.anonymizer.model.RewrittenQuery;
import com.anonymizer.technique.kanonymity.*;

import org.apache.calcite.sql.type.SqlTypeName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end integration tests validating the decoupled {@link AnonymizationExecutor}
 * with {@link CalciteQueryMiddleware} and {@link KAnonymityTechnique} across
 * WHERE filters, JOINs, subqueries, explicit column selections, and multi-QI rules.
 */
class DynamicQueryIntegrationTest {

    private CalciteQueryMiddleware middleware;
    private KAnonymityTechnique technique;
    private CalciteKAnonymityRewriter rewriter;
    private InMemorySpecCache cache;

    private static final List<String> PATIENT_COLS = List.of("ID", "NAME", "AGE", "ZIP");
    private static final List<SqlTypeName> PATIENT_TYPES = List.of(
            SqlTypeName.INTEGER, SqlTypeName.VARCHAR, SqlTypeName.INTEGER, SqlTypeName.VARCHAR);

    private static final List<Object[]> PATIENT_ROWS = List.of(
            new Object[]{1,  "Alice",   21, "10001"},
            new Object[]{2,  "Bob",     22, "10002"},
            new Object[]{3,  "Charlie", 23, "10003"},
            new Object[]{4,  "David",   35, "20001"},
            new Object[]{5,  "Eve",     38, "20002"},
            new Object[]{6,  "Frank",   42, "30001"},
            new Object[]{7,  "Grace",   43, "30002"},
            new Object[]{8,  "Heidi",   44, "30003"},
            new Object[]{9,  "Ivan",    45, "30004"},
            new Object[]{10, "Judy",    65, "40001"},
            new Object[]{11, "Mallory", 70, "40002"},
            new Object[]{12, "Oscar",   75, "40003"}
    );

    private static final List<String> VISIT_COLS = List.of("VISIT_ID", "PATIENT_ID", "VISIT_DATE", "DEPARTMENT");
    private static final List<SqlTypeName> VISIT_TYPES = List.of(
            SqlTypeName.INTEGER, SqlTypeName.INTEGER, SqlTypeName.VARCHAR, SqlTypeName.VARCHAR);

    private static final List<Object[]> VISIT_ROWS = List.of(
            new Object[]{101, 1,  "2024-01-10", "Cardiology"},
            new Object[]{102, 2,  "2024-02-15", "Neurology"},
            new Object[]{103, 3,  "2024-03-20", "Cardiology"},
            new Object[]{104, 4,  "2024-04-01", "Orthopedics"},
            new Object[]{105, 5,  "2024-05-12", "Neurology"},
            new Object[]{106, 6,  "2024-06-15", "Cardiology"},
            new Object[]{107, 6,  "2024-07-20", "Neurology"},
            new Object[]{108, 10, "2024-08-01", "Orthopedics"},
            new Object[]{109, 10, "2024-09-05", "Cardiology"},
            new Object[]{110, 12, "2024-10-10", "Neurology"}
    );

    @BeforeEach
    void setUp() {
        middleware = CalciteQueryMiddleware.builder()
                .addTable("PATIENTS", PATIENT_COLS, PATIENT_TYPES, PATIENT_ROWS)
                .addTable("VISITS", VISIT_COLS, VISIT_TYPES, VISIT_ROWS)
                .schemaVersion("v1")
                .build();
        technique = new KAnonymityTechnique(new DeterministicCoarseningAgent());
        rewriter = new CalciteKAnonymityRewriter();
        cache = new InMemorySpecCache();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (middleware != null) {
            middleware.close();
        }
    }

    private KAnonymitySpec ageRangeBucketSpec(
            int k, double maxSuppression, List<Double> bounds, List<String> labels) {
        return new KAnonymitySpec.Builder()
                .k(k)
                .maxSuppressionRatio(maxSuppression)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(bounds)
                        .labels(labels)
                        .build())
                .build();
    }

    private AnonymizationExecutor makeExecutor() {
        return AnonymizationExecutor.builder()
                .middleware(middleware)
                .registerTechnique(technique)
                .registerRewriter(rewriter)
                .specCache(cache)
                .maxRefinementSteps(3)
                .maxLoopDurationMs(10_000L)
                .enableShapeCache(true)
                .build();
    }

    @Test
    void testWhereFilter_suppressionIsComputedOnFilteredRows() {
        String sql = "SELECT * FROM PATIENTS WHERE AGE > 25";
        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.10,
                List.of(40.0, 60.0), List.of("<40", "40-60", "60+"));

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        assertTrue(rewritten.anonymizedSql().toUpperCase().contains("CASE"));
        assertTrue(rewritten.anonymizedSql().toUpperCase().contains(">= 3"));

        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);
        assertEquals(9, eval.totalEligibleRows());
        assertEquals(7, eval.retainedRows());
        assertTrue(eval.suppressionRatio() > 0.10);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                makeExecutor().execute(sql, spec);
        assertTrue(result.agentInvoked());
        assertTrue(result.finalLossScore() <= result.initialLossScore());
    }

    @Test
    void testJoin_suppressionComputedOnJoinedResult() {
        String sql = "SELECT p.\"AGE\", v.\"DEPARTMENT\" FROM \"PATIENTS\" p "
                + "INNER JOIN \"VISITS\" v ON p.\"ID\" = v.\"PATIENT_ID\"";
        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.50,
                List.of(30.0, 40.0, 60.0), List.of("<30", "30-40", "40-60", "60+"));

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);

        assertEquals(10, eval.totalEligibleRows());
        assertEquals(6, eval.retainedRows());
        assertEquals(0.40, eval.suppressionRatio(), 0.01);
    }

    @Test
    void testSubquery_rewriteHandlesWrappedSelect() {
        String sql = "SELECT * FROM (SELECT \"AGE\", \"ZIP\" FROM \"PATIENTS\" WHERE \"AGE\" < 50)";
        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.10,
                List.of(30.0), List.of("<30", "30+"));

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);

        assertEquals(9, eval.totalEligibleRows());
        assertEquals(9, eval.retainedRows());
        assertEquals(0.0, eval.suppressionRatio(), 0.001);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                makeExecutor().execute(sql, spec);
        assertFalse(result.agentInvoked());
        assertEquals(0.0, result.finalLossScore(), 0.001);
    }

    @Test
    void testExplicitColumnSelection_allGroupsSatisfyK() {
        String sql = "SELECT \"AGE\", \"ZIP\" FROM \"PATIENTS\"";
        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.20,
                List.of(30.0, 60.0), List.of("<30", "30-60", "60+"));

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);

        assertEquals(12, eval.totalEligibleRows());
        assertEquals(12, eval.retainedRows());
        assertEquals(0.0, eval.suppressionRatio(), 0.001);
    }

    @Test
    void testPrefixMask_onJoinedResult() {
        String sql = "SELECT v.\"DEPARTMENT\" FROM \"PATIENTS\" p "
                + "INNER JOIN \"VISITS\" v ON p.\"ID\" = v.\"PATIENT_ID\"";

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.25)
                .addQiRule(new QiRule.Builder()
                        .columnName("DEPARTMENT")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(3)
                        .minPrefixLength(1)
                        .maskSuffix("***")
                        .build())
                .build();

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        assertTrue(rewritten.anonymizedSql().toUpperCase().contains("SUBSTRING"));

        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);
        assertEquals(10, eval.totalEligibleRows());
        assertEquals(8, eval.retainedRows());
        assertEquals(0.20, eval.suppressionRatio(), 0.01);
    }

    @Test
    void testMultipleQiColumns_crossProductEquivalenceClasses() {
        String sql = "SELECT * FROM \"PATIENTS\"";

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(2)
                .maxSuppressionRatio(0.50)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(30.0, 60.0))
                        .labels(List.of("<30", "30-60", "60+"))
                        .build())
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(1)
                        .minPrefixLength(1)
                        .maskSuffix("****")
                        .build())
                .build();

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        String upper = rewritten.anonymizedSql().toUpperCase();
        assertTrue(upper.contains("CASE"));
        assertTrue(upper.contains("SUBSTRING"));
        assertTrue(upper.contains("GROUP BY"));

        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);
        assertEquals(12, eval.totalEligibleRows());
        assertEquals(12, eval.retainedRows());
        assertEquals(0.0, eval.suppressionRatio(), 0.001);
    }

    @Test
    void testEmptyResultSet_zeroSuppression() {
        String sql = "SELECT * FROM \"PATIENTS\" WHERE \"AGE\" > 100";
        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.10,
                List.of(50.0), List.of("<50", "50+"));

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                makeExecutor().execute(sql, spec);
        assertEquals(0.0, result.finalLossScore(), 0.001);
        assertFalse(result.agentInvoked());
    }

    @Test
    void testWhereFilter_coarseningLoopRunsAndImproves() {
        String sql = "SELECT * FROM \"PATIENTS\" WHERE \"AGE\" >= 30";
        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.20,
                List.of(35.0, 40.0, 45.0, 60.0),
                List.of("<35", "35-40", "40-45", "45-60", "60+"));

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                makeExecutor().execute(sql, spec);

        assertTrue(result.agentInvoked());
        assertTrue(result.stepsExecuted() >= 1);
        assertTrue(result.finalLossScore() <= result.initialLossScore());
    }

    @Test
    void testSuppressStrategy_allRowsSameGroup() {
        String sql = "SELECT * FROM \"PATIENTS\"";
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.10)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.SUPPRESS)
                        .maskSuffix("XXXXX")
                        .build())
                .build();

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        assertTrue(rewritten.anonymizedSql().contains("XXXXX"));

        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);
        assertEquals(12, eval.totalEligibleRows());
        assertEquals(12, eval.retainedRows());
        assertEquals(0.0, eval.suppressionRatio(), 0.001);
    }

    @Test
    void testJoinWithWhereFilter_complexQuery() {
        String sql = "SELECT p.\"AGE\" FROM \"PATIENTS\" p "
                + "INNER JOIN \"VISITS\" v ON p.\"ID\" = v.\"PATIENT_ID\" "
                + "WHERE v.\"DEPARTMENT\" = 'Cardiology'";

        KAnonymitySpec spec = ageRangeBucketSpec(3, 0.50,
                List.of(30.0), List.of("<30", "30+"));

        RewrittenQuery rewritten = rewriter.rewrite(sql, spec, middleware);
        KAnonymityEvaluation eval = technique.evaluate(sql, rewritten, spec, middleware);

        assertEquals(4, eval.totalEligibleRows());
        assertEquals(0, eval.retainedRows());
        assertEquals(1.0, eval.suppressionRatio(), 0.001);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                makeExecutor().execute(sql, spec);
        assertTrue(result.agentInvoked());
    }

    @Test
    void testQiRuleForColumnNotInQueryOutputThrowsException() {
        String sql = "SELECT \"AGE\" FROM \"PATIENTS\"";

        KAnonymitySpec specWithZip = new KAnonymitySpec.Builder()
                .k(2)
                .maxSuppressionRatio(0.20)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(30.0))
                        .labels(List.of("<30", "30+"))
                        .build())
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(2)
                        .maskSuffix("***")
                        .build())
                .build();

        IllegalArgumentException rewriterEx = assertThrows(IllegalArgumentException.class, () ->
                rewriter.rewrite(sql, specWithZip, middleware));
        assertTrue(rewriterEx.getMessage().contains("ZIP"));

        IllegalArgumentException executorEx = assertThrows(IllegalArgumentException.class, () ->
                makeExecutor().execute(sql, specWithZip));
        assertTrue(executorEx.getMessage().contains("ZIP"));
    }
}
