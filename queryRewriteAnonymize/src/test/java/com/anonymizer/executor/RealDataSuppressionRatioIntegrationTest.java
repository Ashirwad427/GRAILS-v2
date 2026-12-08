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
 * End-to-end integration test executing real queries over actual dataset rows
 * via {@link CalciteQueryMiddleware} and measuring real suppression ratios.
 */
class RealDataSuppressionRatioIntegrationTest {

    private CalciteQueryMiddleware middleware;
    private KAnonymityTechnique technique;
    private CalciteKAnonymityRewriter rewriter;
    private InMemorySpecCache cache;

    @BeforeEach
    void setUp() {
        List<String> colNames = List.of("ID", "NAME", "AGE", "ZIP");
        List<SqlTypeName> colTypes = List.of(
                SqlTypeName.INTEGER, SqlTypeName.VARCHAR, SqlTypeName.INTEGER, SqlTypeName.VARCHAR);

        List<Object[]> rows = List.of(
                new Object[]{1, "Alice", 21, "10001"},
                new Object[]{2, "Bob", 22, "10002"},
                new Object[]{3, "Charlie", 23, "10003"},
                new Object[]{4, "David", 35, "20001"},
                new Object[]{5, "Eve", 38, "20002"},
                new Object[]{6, "Frank", 42, "30001"},
                new Object[]{7, "Grace", 43, "30002"},
                new Object[]{8, "Heidi", 44, "30003"},
                new Object[]{9, "Ivan", 45, "30004"},
                new Object[]{10, "Judy", 65, "40001"},
                new Object[]{11, "Mallory", 70, "40002"},
                new Object[]{12, "Oscar", 75, "40003"}
        );

        middleware = CalciteQueryMiddleware.builder()
                .addTable("PATIENTS", colNames, colTypes, rows)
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

    @Test
    void testRealDataSuppressionRatioCalculation() {
        KAnonymitySpec baseline = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.20)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(30.0, 40.0, 60.0))
                        .labels(List.of("<30", "30-40", "40-60", "60+"))
                        .build())
                .build();

        RewrittenQuery rewritten = rewriter.rewrite("SELECT * FROM PATIENTS", baseline, middleware);
        KAnonymityEvaluation eval = technique.evaluate("SELECT * FROM PATIENTS", rewritten, baseline, middleware);

        assertEquals(12, eval.totalEligibleRows());
        assertEquals(10, eval.retainedRows());
        assertEquals(2, eval.suppressedRows());
        assertEquals(2.0 / 12.0, eval.suppressionRatio(), 0.001);
        assertTrue(eval.isSatisfied());
    }

    @Test
    void testRealDataReactiveCoarseningLoop() {
        KAnonymitySpec baseline = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.10)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(30.0, 40.0, 60.0))
                        .labels(List.of("<30", "30-40", "40-60", "60+"))
                        .build())
                .build();

        AnonymizationExecutor executor = AnonymizationExecutor.builder()
                .middleware(middleware)
                .registerTechnique(technique)
                .registerRewriter(rewriter)
                .specCache(cache)
                .maxRefinementSteps(2)
                .maxLoopDurationMs(10_000L)
                .enableShapeCache(true)
                .build();

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                executor.execute("SELECT * FROM PATIENTS", baseline);

        assertTrue(result.agentInvoked());
        assertEquals(1, result.stepsExecuted());
        assertEquals(2.0 / 12.0, result.initialLossScore(), 0.001);
        assertEquals(0.0, result.finalLossScore(), 0.001);
        assertTrue(result.satisfied());
        assertFalse(result.cappedAtMaxSteps());

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> cachedResult =
                executor.execute("SELECT * FROM PATIENTS", baseline);
        assertTrue(cachedResult.cacheHit());
        assertFalse(cachedResult.agentInvoked());
    }
}
