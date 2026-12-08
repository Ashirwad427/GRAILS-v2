package com.anonymizer.technique.kanonymity;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class KAnonymityValidatorTest {

    @Test
    void validRangeBucketsSpec() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.1)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(20.0, 40.0))
                        .labels(List.of("<20", "20-40", "40+"))
                        .build())
                .build();

        Map<String, String> schema = Map.of("AGE", "INTEGER");
        List<String> errors = KAnonymityValidator.validate(spec, schema);
        assertTrue(errors.isEmpty(), "Expected no errors but got: " + errors);
    }

    @Test
    void rejectsMismatchedBoundsLabels() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(20.0, 40.0))
                        .labels(List.of("<20", "20-40"))
                        .build())
                .build();

        List<String> errors = KAnonymityValidator.validate(spec, null);
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("labels.size()")));
    }

    @Test
    void rejectsNonMonotonicBounds() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(40.0, 20.0))
                        .labels(List.of("a", "b", "c"))
                        .build())
                .build();

        List<String> errors = KAnonymityValidator.validate(spec, null);
        assertTrue(errors.stream().anyMatch(e -> e.contains("strictly ascending")));
    }

    @Test
    void rejectsNonNumericColumnForRangeBuckets() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("NAME")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(10.0))
                        .labels(List.of("a", "b"))
                        .build())
                .build();

        Map<String, String> schema = Map.of("NAME", "VARCHAR");
        List<String> errors = KAnonymityValidator.validate(spec, schema);
        assertTrue(errors.stream().anyMatch(e -> e.contains("numeric")));
    }

    @Test
    void rejectsMissingColumn() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("NONEXISTENT")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();

        Map<String, String> schema = Map.of("AGE", "INTEGER");
        List<String> errors = KAnonymityValidator.validate(spec, schema);
        assertTrue(errors.stream().anyMatch(e -> e.contains("not found")));
    }

    @Test
    void rejectsPrefixLengthBelowMinimum() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(1)
                        .minPrefixLength(2)
                        .build())
                .build();

        List<String> errors = KAnonymityValidator.validate(spec, null);
        assertTrue(errors.stream().anyMatch(e -> e.contains("prefixLength")));
    }

    @Test
    void isCoarserThan_fewerBounds() {
        KAnonymitySpec prev = specWithBounds(List.of(20.0, 40.0, 60.0));
        KAnonymitySpec next = specWithBounds(List.of(30.0, 60.0));
        assertTrue(KAnonymityValidator.isCoarserThan(prev, next));
    }

    @Test
    void isCoarserThan_moreBoundsIsNotCoarser() {
        KAnonymitySpec prev = specWithBounds(List.of(30.0));
        KAnonymitySpec next = specWithBounds(List.of(20.0, 40.0, 60.0));
        assertFalse(KAnonymityValidator.isCoarserThan(prev, next));
    }

    @Test
    void isCoarserThan_shorterPrefixIsCoarser() {
        KAnonymitySpec prev = specWithPrefix(3);
        KAnonymitySpec next = specWithPrefix(2);
        assertTrue(KAnonymityValidator.isCoarserThan(prev, next));
    }

    @Test
    void isCoarserThan_longerPrefixIsNotCoarser() {
        KAnonymitySpec prev = specWithPrefix(2);
        KAnonymitySpec next = specWithPrefix(4);
        assertFalse(KAnonymityValidator.isCoarserThan(prev, next));
    }

    @Test
    void isCoarserThan_escalateToSuppress() {
        KAnonymitySpec prev = specWithPrefix(3);
        KAnonymitySpec next = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();
        assertTrue(KAnonymityValidator.isCoarserThan(prev, next));
    }

    @Test
    void isCoarserThan_loweringKFails() {
        KAnonymitySpec prev = new KAnonymitySpec.Builder().k(5)
                .addQiRule(new QiRule.Builder().columnName("X").strategy(QiStrategy.SUPPRESS).build())
                .build();
        KAnonymitySpec next = new KAnonymitySpec.Builder().k(3)
                .addQiRule(new QiRule.Builder().columnName("X").strategy(QiStrategy.SUPPRESS).build())
                .build();
        assertFalse(KAnonymityValidator.isCoarserThan(prev, next));
    }

    @Test
    void rejectsColumnNotInQueryOutputEvenIfInTable() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(2)
                .addQiRule(new QiRule.Builder().columnName("AGE").strategy(QiStrategy.SUPPRESS).build())
                .addQiRule(new QiRule.Builder().columnName("ZIP").strategy(QiStrategy.SUPPRESS).build())
                .build();

        List<String> errors = KAnonymityValidator.validateQueryColumns(spec, List.of("AGE"));
        assertFalse(errors.isEmpty());
        assertTrue(errors.get(0).contains("ZIP"));
    }

    @Test
    void acceptsWhenAllQiRulesPresentInQueryOutput() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(2)
                .addQiRule(new QiRule.Builder().columnName("AGE").strategy(QiStrategy.SUPPRESS).build())
                .addQiRule(new QiRule.Builder().columnName("ZIP").strategy(QiStrategy.SUPPRESS).build())
                .build();

        List<String> errors = KAnonymityValidator.validateQueryColumns(spec, List.of("ID", "NAME", "AGE", "ZIP"));
        assertTrue(errors.isEmpty());
    }

    private KAnonymitySpec specWithBounds(List<Double> bounds) {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i <= bounds.size(); i++) labels.add("label" + i);
        return new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(bounds)
                        .labels(labels)
                        .build())
                .build();
    }

    private KAnonymitySpec specWithPrefix(int len) {
        return new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(len)
                        .minPrefixLength(1)
                        .build())
                .build();
    }
}
