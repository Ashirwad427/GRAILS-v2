package com.anonymizer.spi;

import java.util.List;
import java.util.Map;

/**
 * Result of evaluating a rewritten query for a given anonymisation technique.
 */
public interface TechniqueEvaluation {

    /**
     * Returns {@code true} if the evaluated output satisfies the technique's
     * anonymisation and utility requirements (no further refinement needed).
     */
    boolean isSatisfied();

    /**
     * Returns {@code true} if the underlying query scope contains zero rows.
     */
    boolean isEmptyResult();

    /**
     * Scalar utility/quality loss score in {@code [0.0, +inf)} where lower is
     * better (for example, suppression ratio for k-anonymity).
     */
    double lossScore();

    /**
     * The anonymised result rows produced by executing the rewritten query.
     */
    List<Map<String, Object>> resultRows();
}
