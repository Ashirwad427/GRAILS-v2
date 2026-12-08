package com.anonymizer.executor;

import com.anonymizer.cache.InMemorySpecCache;
import com.anonymizer.model.AnonymizationExecutionResult;
import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.model.RewrittenQuery;
import com.anonymizer.spi.*;
import com.anonymizer.technique.kanonymity.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link AnonymizationExecutor} using a stub {@link QueryMiddleware}
 * (verifying zero coupling to Apache Calcite) plus extensibility tests proving
 * custom techniques with their own prerequisite models and custom middlewares
 * plug in cleanly.
 */
class AnonymizationExecutorTest {

    // --- Stub QueryMiddleware (non-Calcite) ---

    static class StubQueryMiddleware implements QueryMiddleware {
        private final List<Long> totalCounts = new ArrayList<>();
        private final List<Long> retainedCounts = new ArrayList<>();
        private int countIndex = 0;
        private int execIndex = 0;

        void addOutcome(long totalEligible, long retained) {
            totalCounts.add(totalEligible);
            retainedCounts.add(retained);
        }

        @Override
        public String id() {
            return "stub";
        }

        @Override
        public QueryAnalysis analyze(String sql) {
            return new QueryAnalysis(
                    List.of("AGE", "ZIP", "NAME"),
                    Map.of("AGE", "INTEGER", "ZIP", "VARCHAR", "NAME", "VARCHAR"),
                    Set.of("PATIENTS"),
                    QueryAnalysis.computeDefaultShapeHash(sql));
        }

        @Override
        public List<Map<String, Object>> executeQuery(String sql) {
            if (retainedCounts.isEmpty()) return List.of();
            int idx = Math.min(execIndex, retainedCounts.size() - 1);
            execIndex++;
            long count = retainedCounts.get(idx);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                rows.add(Map.of("row", i));
            }
            return rows;
        }

        @Override
        public long countRows(String sql) {
            if (totalCounts.isEmpty()) return 0L;
            int idx = Math.min(countIndex, totalCounts.size() - 1);
            countIndex++;
            return totalCounts.get(idx);
        }

        @Override
        public Optional<SchemaCatalog> schemaCatalog() {
            return Optional.of(new StubSchemaCatalog());
        }
    }

    static class StubSchemaCatalog implements SchemaCatalog {
        @Override public Set<String> getColumnNames(String s, String t) {
            return Set.of("AGE", "ZIP", "NAME");
        }
        @Override public String getColumnType(String s, String t, String c) {
            return c.equalsIgnoreCase("AGE") ? "INTEGER" : "VARCHAR";
        }
        @Override public Map<String, String> getTableSchema(String s, String t) {
            return Map.of("AGE", "INTEGER", "ZIP", "VARCHAR", "NAME", "VARCHAR");
        }
        @Override public String getSchemaVersion() { return "v1"; }
    }

    static class StubKAnonymityRewriter implements TechniqueRewriter<KAnonymitySpec> {
        @Override public String techniqueId() { return KAnonymityTechnique.ID; }
        @Override public String middlewareId() { return "stub"; }
        @Override public Class<KAnonymitySpec> specType() { return KAnonymitySpec.class; }

        @Override
        public RewrittenQuery rewrite(String originalSql, KAnonymitySpec spec, QueryMiddleware middleware) {
            return new RewrittenQuery("STUB_REWRITTEN:" + originalSql + ":k=" + spec.k());
        }
    }

    static class TrackingCoarseningAgent
            implements RefinementAgent<KAnonymitySpec, KAnonymityEvaluation> {
        private int invocationCount = 0;
        private final List<Optional<KAnonymitySpec>> responses = new ArrayList<>();

        void addResponse(KAnonymitySpec spec) {
            responses.add(Optional.of(spec));
        }

        @Override
        public Optional<KAnonymitySpec> proposeRefinement(
                RefinementContext<KAnonymitySpec, KAnonymityEvaluation> context) {
            int idx = Math.min(invocationCount, responses.size() - 1);
            invocationCount++;
            if (idx < 0 || responses.isEmpty()) return Optional.empty();
            return responses.get(idx);
        }

        int getInvocationCount() { return invocationCount; }
    }

    private InMemorySpecCache cache;

    @BeforeEach
    void setUp() {
        cache = new InMemorySpecCache();
    }

    private KAnonymitySpec baselineSpec() {
        return new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(20.0, 40.0, 60.0))
                        .labels(List.of("<20", "20-40", "40-60", "60+"))
                        .build())
                .build();
    }

    private AnonymizationExecutor buildExecutor(
            QueryMiddleware middleware,
            RefinementAgent<KAnonymitySpec, KAnonymityEvaluation> agent,
            int maxSteps,
            boolean enableCache) {
        return AnonymizationExecutor.builder()
                .middleware(middleware)
                .registerTechnique(new KAnonymityTechnique(agent))
                .registerRewriter(new StubKAnonymityRewriter())
                .specCache(cache)
                .maxRefinementSteps(maxSteps)
                .maxLoopDurationMs(10_000L)
                .enableShapeCache(enableCache)
                .build();
    }

    @Test
    void test1_baselineSatisfies_noAgentCall() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(100, 90);

        TrackingCoarseningAgent agent = new TrackingCoarseningAgent();
        AnonymizationExecutor executor = buildExecutor(middleware, agent, 2, true);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                executor.execute("SELECT * FROM PATIENTS", baselineSpec());

        assertEquals(KAnonymityTechnique.ID, result.techniqueId());
        assertEquals("stub", result.middlewareId());
        assertFalse(result.agentInvoked());
        assertEquals(0, result.stepsExecuted());
        assertEquals(0.10, result.initialLossScore(), 0.001);
        assertEquals(0.10, result.finalLossScore(), 0.001);
        assertTrue(result.satisfied());
        assertFalse(result.cappedAtMaxSteps());
        assertFalse(result.budgetExceeded());
        assertEquals(0, agent.getInvocationCount());
    }

    @Test
    void test2_refinementSucceeds_cacheHitOnReplay() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(100, 50); // baseline: 0.50 > 0.20
        middleware.addOutcome(100, 90); // step 1: 0.10 <= 0.20

        KAnonymitySpec coarserSpec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(40.0))
                        .labels(List.of("<40", "40+"))
                        .build())
                .build();

        TrackingCoarseningAgent agent = new TrackingCoarseningAgent();
        agent.addResponse(coarserSpec);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                buildExecutor(middleware, agent, 2, true)
                        .execute("SELECT * FROM PATIENTS", baselineSpec());

        assertTrue(result.agentInvoked());
        assertEquals(1, result.stepsExecuted());
        assertEquals(0.50, result.initialLossScore(), 0.001);
        assertEquals(0.10, result.finalLossScore(), 0.001);
        assertTrue(result.satisfied());
        assertFalse(result.cappedAtMaxSteps());
        assertFalse(result.cacheHit());

        StubQueryMiddleware middleware2 = new StubQueryMiddleware();
        middleware2.addOutcome(100, 90);
        TrackingCoarseningAgent agent2 = new TrackingCoarseningAgent();

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> replay =
                buildExecutor(middleware2, agent2, 2, true)
                        .execute("SELECT * FROM PATIENTS", baselineSpec());

        assertTrue(replay.cacheHit());
        assertFalse(replay.agentInvoked());
        assertEquals(0, replay.stepsExecuted());
        assertEquals(0, agent2.getInvocationCount());
    }

    @Test
    void test3_cappedAtMaxSteps() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(100, 50); // 0.50
        middleware.addOutcome(100, 55); // 0.45
        middleware.addOutcome(100, 60); // 0.40

        KAnonymitySpec coarser1 = new KAnonymitySpec.Builder()
                .k(3).maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE").strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(40.0)).labels(List.of("<40", "40+")).build())
                .build();
        KAnonymitySpec coarser2 = new KAnonymitySpec.Builder()
                .k(3).maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE").strategy(QiStrategy.SUPPRESS).build())
                .build();

        TrackingCoarseningAgent agent = new TrackingCoarseningAgent();
        agent.addResponse(coarser1);
        agent.addResponse(coarser2);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                buildExecutor(middleware, agent, 2, false)
                        .execute("SELECT * FROM PATIENTS", baselineSpec());

        assertTrue(result.agentInvoked());
        assertTrue(result.cappedAtMaxSteps());
        assertEquals(2, result.stepsExecuted());
        assertFalse(result.satisfied());
        assertTrue(result.finalLossScore() > 0.2);
    }

    @Test
    void test4_invalidSpecRejectedSafely() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(100, 50);

        KAnonymitySpec finerSpec = new KAnonymitySpec.Builder()
                .k(3).maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE").strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(10.0, 20.0, 30.0, 40.0, 50.0, 60.0))
                        .labels(List.of("<10", "10-20", "20-30", "30-40", "40-50", "50-60", "60+"))
                        .build())
                .build();

        TrackingCoarseningAgent agent = new TrackingCoarseningAgent();
        agent.addResponse(finerSpec);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                buildExecutor(middleware, agent, 2, false)
                        .execute("SELECT * FROM PATIENTS", baselineSpec());

        assertTrue(result.agentInvoked());
        assertEquals(0, result.stepsExecuted());
        assertNotNull(result.finalSpec());
        assertEquals(3, result.finalSpec().k());
    }

    @Test
    void test5_emptyResultSet() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(0, 0);

        TrackingCoarseningAgent agent = new TrackingCoarseningAgent();

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                buildExecutor(middleware, agent, 2, false)
                        .execute("SELECT * FROM PATIENTS", baselineSpec());

        assertEquals(0.0, result.initialLossScore());
        assertEquals(0.0, result.finalLossScore());
        assertFalse(result.agentInvoked());
        assertEquals(0, result.stepsExecuted());
        assertFalse(result.cappedAtMaxSteps());
        assertFalse(result.budgetExceeded());
    }

    @Test
    void testAgentExceptionHandledGracefully() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(100, 50);

        RefinementAgent<KAnonymitySpec, KAnonymityEvaluation> throwingAgent = ctx -> {
            throw new RuntimeException("Agent unavailable");
        };

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                buildExecutor(middleware, throwingAgent, 2, false)
                        .execute("SELECT * FROM PATIENTS", baselineSpec());

        assertTrue(result.agentInvoked());
        assertEquals(0, result.stepsExecuted());
        assertNotNull(result.finalSpec());
    }

    @Test
    void testNoOpSpecStopsLoop() {
        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(100, 50);

        KAnonymitySpec baseline = baselineSpec();
        TrackingCoarseningAgent agent = new TrackingCoarseningAgent();
        agent.addResponse(baseline);

        AnonymizationExecutionResult<KAnonymitySpec, KAnonymityEvaluation> result =
                buildExecutor(middleware, agent, 3, false)
                        .execute("SELECT * FROM PATIENTS", baseline);

        assertTrue(result.agentInvoked());
        assertEquals(0, result.stepsExecuted());
    }

    // --- Extensibility test: custom technique with distinct prerequisite model + portable rewriter ---

    record RedactionSpec(List<String> columnsToRedact, String replacement)
            implements AnonymizationSpec {
        @Override public String techniqueId() { return "column-redaction"; }
        @Override public String policyCacheKey() { return String.join(",", columnsToRedact) + "=" + replacement; }
    }

    record RedactionEvaluation(List<Map<String, Object>> resultRows)
            implements TechniqueEvaluation {
        @Override public boolean isSatisfied() { return true; }
        @Override public boolean isEmptyResult() { return resultRows.isEmpty(); }
        @Override public double lossScore() { return 0.0; }
    }

    @Test
    void testCustomTechniqueWithDifferentPrerequisiteModelPlugsIntoExecutor() {
        AnonymizationTechnique<RedactionSpec, RedactionEvaluation> redactionTechnique =
                new AnonymizationTechnique<>() {
                    @Override public String id() { return "column-redaction"; }
                    @Override public Class<RedactionSpec> specType() { return RedactionSpec.class; }

                    @Override
                    public List<String> validateSpec(
                            RedactionSpec spec, QueryAnalysis analysis, SchemaCatalog catalog) {
                        List<String> errors = new ArrayList<>();
                        for (String col : spec.columnsToRedact()) {
                            if (!analysis.outputColumns().contains(col)) {
                                errors.add("Column missing from query output: " + col);
                            }
                        }
                        return errors;
                    }

                    @Override
                    public RedactionEvaluation evaluate(
                            String originalSql, RewrittenQuery rewritten, RedactionSpec spec, QueryMiddleware mw) {
                        return new RedactionEvaluation(mw.executeQuery(rewritten.anonymizedSql()));
                    }
                };

        TechniqueRewriter<RedactionSpec> portableRedactionRewriter = new TechniqueRewriter<>() {
            @Override public String techniqueId() { return "column-redaction"; }
            @Override public String middlewareId() { return TechniqueRewriter.ANY_MIDDLEWARE; }
            @Override public Class<RedactionSpec> specType() { return RedactionSpec.class; }

            @Override
            public RewrittenQuery rewrite(String originalSql, RedactionSpec spec, QueryMiddleware mw) {
                return new RewrittenQuery("REDACTED(" + spec.columnsToRedact() + ") FROM (" + originalSql + ")");
            }
        };

        StubQueryMiddleware middleware = new StubQueryMiddleware();
        middleware.addOutcome(5, 5);

        AnonymizationExecutor executor = AnonymizationExecutor.builder()
                .middleware(middleware)
                .registerTechnique(redactionTechnique)
                .registerRewriter(portableRedactionRewriter)
                .specCache(cache)
                .build();

        RedactionSpec spec = new RedactionSpec(List.of("NAME"), "[REDACTED]");
        AnonymizationExecutionResult<RedactionSpec, RedactionEvaluation> result =
                executor.execute("SELECT NAME, AGE FROM PATIENTS", spec);

        assertEquals("column-redaction", result.techniqueId());
        assertEquals("stub", result.middlewareId());
        assertTrue(result.satisfied());
        assertFalse(result.agentInvoked());
        assertEquals(5, result.resultRows().size());
        assertTrue(result.rewrittenSql().contains("REDACTED([NAME])"));

        // Invalid column in custom spec is rejected by technique validation
        RedactionSpec badSpec = new RedactionSpec(List.of("SSN"), "[REDACTED]");
        assertThrows(IllegalArgumentException.class, () ->
                executor.execute("SELECT NAME, AGE FROM PATIENTS", badSpec));
    }
}
