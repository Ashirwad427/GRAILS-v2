package com.anonymizer.technique.kanonymity;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KAnonymityEvaluationTest {

    @Test
    void suppressionRatioAndSatisfactionComputation() {
        KAnonymityEvaluation eval = new KAnonymityEvaluation(100, 80, 0.25, List.of());
        assertEquals(20, eval.suppressedRows());
        assertEquals(0.20, eval.suppressionRatio(), 0.001);
        assertEquals(0.20, eval.lossScore(), 0.001);
        assertTrue(eval.isSatisfied());
        assertFalse(eval.isEmptyResult());
    }

    @Test
    void emptyResultSetReturnsZeroRatioAndSatisfied() {
        KAnonymityEvaluation eval = new KAnonymityEvaluation(0, 0, 0.10, List.of());
        assertEquals(0, eval.suppressedRows());
        assertEquals(0.0, eval.suppressionRatio());
        assertTrue(eval.isEmptyResult());
        assertTrue(eval.isSatisfied());
    }

    @Test
    void fullRetentionReturnsZeroRatio() {
        KAnonymityEvaluation eval = new KAnonymityEvaluation(50, 50, 0.0, List.of());
        assertEquals(0, eval.suppressedRows());
        assertEquals(0.0, eval.suppressionRatio());
        assertTrue(eval.isSatisfied());
    }

    @Test
    void fullSuppressionReturnsOneRatioAndUnsatisfied() {
        KAnonymityEvaluation eval = new KAnonymityEvaluation(100, 0, 0.20, List.of());
        assertEquals(100, eval.suppressedRows());
        assertEquals(1.0, eval.suppressionRatio());
        assertFalse(eval.isSatisfied());
    }
}
