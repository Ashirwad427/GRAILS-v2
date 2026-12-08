package com.anonymizer.technique.kanonymity;

import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.spi.RefinementContext;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DeterministicCoarseningAgentTest {

    private RefinementContext<KAnonymitySpec, KAnonymityEvaluation> contextFor(KAnonymitySpec spec) {
        KAnonymityEvaluation eval = new KAnonymityEvaluation(100, 50, spec.maxSuppressionRatio(), List.of());
        QueryAnalysis analysis = new QueryAnalysis(List.of("AGE", "ZIP"), Map.of(), Set.of("PATIENTS"), "h1");
        return new RefinementContext<>(spec, eval, List.of(spec), analysis);
    }

    @Test
    void coarsensRangeBucketsByHalvingBounds() {
        DeterministicCoarseningAgent agent = new DeterministicCoarseningAgent();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(20.0, 40.0, 60.0, 80.0))
                        .labels(List.of("<20", "20-40", "40-60", "60-80", "80+"))
                        .build())
                .build();

        Optional<KAnonymitySpec> result = agent.proposeRefinement(contextFor(spec));

        assertTrue(result.isPresent());
        KAnonymitySpec coarser = result.get();
        QiRule newRule = coarser.qiRules().get(0);
        assertTrue(newRule.bounds().size() < spec.qiRules().get(0).bounds().size());
        assertTrue(KAnonymityValidator.isCoarserThan(spec, coarser));
    }

    @Test
    void coarsensPrefixMaskByReducingLength() {
        DeterministicCoarseningAgent agent = new DeterministicCoarseningAgent();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(4)
                        .minPrefixLength(1)
                        .build())
                .build();

        Optional<KAnonymitySpec> result = agent.proposeRefinement(contextFor(spec));

        assertTrue(result.isPresent());
        QiRule newRule = result.get().qiRules().get(0);
        assertEquals(QiStrategy.PREFIX_MASK, newRule.strategy());
        assertEquals(3, newRule.prefixLength());
        assertTrue(KAnonymityValidator.isCoarserThan(spec, result.get()));
    }

    @Test
    void escalatesToSuppressWhenPrefixAtMinimum() {
        DeterministicCoarseningAgent agent = new DeterministicCoarseningAgent();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(1)
                        .minPrefixLength(1)
                        .build())
                .build();

        Optional<KAnonymitySpec> result = agent.proposeRefinement(contextFor(spec));

        assertTrue(result.isPresent());
        assertEquals(QiStrategy.SUPPRESS, result.get().qiRules().get(0).strategy());
        assertTrue(KAnonymityValidator.isCoarserThan(spec, result.get()));
    }

    @Test
    void coarsenedRangeBucketsHaveDynamicLabels() {
        DeterministicCoarseningAgent agent = new DeterministicCoarseningAgent();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(20.0, 40.0, 60.0, 80.0))
                        .labels(List.of("<20", "20-40", "40-60", "60-80", "80+"))
                        .build())
                .build();

        Optional<KAnonymitySpec> result = agent.proposeRefinement(contextFor(spec));

        assertTrue(result.isPresent());
        QiRule coarsened = result.get().qiRules().get(0);
        assertEquals(List.of(40.0, 80.0), coarsened.bounds());
        assertEquals(List.of("<40", "40-80", "80+"), coarsened.labels());
    }

    @Test
    void coarsenedRangeBucketsSecondPassProducesDynamicLabels() {
        DeterministicCoarseningAgent agent = new DeterministicCoarseningAgent();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(40.0, 80.0))
                        .labels(List.of("<40", "40-80", "80+"))
                        .build())
                .build();

        Optional<KAnonymitySpec> result = agent.proposeRefinement(contextFor(spec));

        assertTrue(result.isPresent());
        QiRule coarsened = result.get().qiRules().get(0);
        assertEquals(List.of(80.0), coarsened.bounds());
        assertEquals(List.of("<80", "80+"), coarsened.labels());
    }

    @Test
    void buildLabelsFromBoundsVariousInputs() {
        assertEquals(List.of("<45", "45+"),
                DeterministicCoarseningAgent.buildLabelsFromBounds(List.of(45.0)));
        assertEquals(List.of("<30", "30-60", "60+"),
                DeterministicCoarseningAgent.buildLabelsFromBounds(List.of(30.0, 60.0)));
        assertEquals(List.of("<20", "20-40", "40-60", "60+"),
                DeterministicCoarseningAgent.buildLabelsFromBounds(List.of(20.0, 40.0, 60.0)));
        assertEquals(List.of("ALL"),
                DeterministicCoarseningAgent.buildLabelsFromBounds(List.of()));
        assertEquals(List.of("<10.5", "10.5+"),
                DeterministicCoarseningAgent.buildLabelsFromBounds(List.of(10.5)));
    }

    @Test
    void returnsEmptyWhenFullySuppressed() {
        DeterministicCoarseningAgent agent = new DeterministicCoarseningAgent();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();

        Optional<KAnonymitySpec> result = agent.proposeRefinement(contextFor(spec));
        assertTrue(result.isEmpty(), "No further coarsening possible from SUPPRESS");
    }
}
