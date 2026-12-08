package com.anonymizer.technique.kanonymity;

/**
 * Configuration for the row-suppression behaviour of the k-anonymity technique.
 *
 * @param maxSuppressionRatio maximum fraction of eligible rows that may be
 *                            suppressed (in [0.0, 1.0])
 */
public record SuppressionConfig(double maxSuppressionRatio) {

    public SuppressionConfig {
        if (maxSuppressionRatio < 0.0 || maxSuppressionRatio > 1.0) {
            throw new IllegalArgumentException(
                    "maxSuppressionRatio must be in [0.0, 1.0], got " + maxSuppressionRatio);
        }
    }
}
