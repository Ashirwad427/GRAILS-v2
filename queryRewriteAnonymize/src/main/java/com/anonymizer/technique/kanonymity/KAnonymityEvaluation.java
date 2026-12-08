package com.anonymizer.technique.kanonymity;

import com.anonymizer.spi.TechniqueEvaluation;

import java.util.List;
import java.util.Map;

/**
 * K-anonymity evaluation metrics and retained rows produced by executing a
 * generalized query.
 */
public record KAnonymityEvaluation(
        long totalEligibleRows,
        long retainedRows,
        double maxSuppressionRatio,
        List<BucketStats> bucketStats,
        List<Map<String, Object>> resultRows
) implements TechniqueEvaluation {

    public KAnonymityEvaluation {
        bucketStats = bucketStats == null ? List.of() : List.copyOf(bucketStats);
        resultRows = resultRows == null ? List.of() : List.copyOf(resultRows);
    }

    public KAnonymityEvaluation(
            long totalEligibleRows,
            long retainedRows,
            double maxSuppressionRatio,
            List<BucketStats> bucketStats) {
        this(totalEligibleRows, retainedRows, maxSuppressionRatio, bucketStats, List.of());
    }

    /** Rows suppressed by the {@code eq_count >= k} filter. */
    public long suppressedRows() {
        return totalEligibleRows - retainedRows;
    }

    /**
     * Suppression ratio: fraction of eligible rows that are suppressed.
     * Returns 0.0 when there are no eligible rows.
     */
    public double suppressionRatio() {
        if (totalEligibleRows == 0) {
            return 0.0;
        }
        return (double) suppressedRows() / totalEligibleRows;
    }

    @Override
    public boolean isSatisfied() {
        return isEmptyResult() || suppressionRatio() <= maxSuppressionRatio;
    }

    @Override
    public boolean isEmptyResult() {
        return totalEligibleRows == 0;
    }

    @Override
    public double lossScore() {
        return suppressionRatio();
    }
}
