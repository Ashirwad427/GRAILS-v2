package com.anonymizer.technique.kanonymity;

/**
 * Statistics about one equivalence-class bucket produced during k-anonymity
 * query evaluation.
 *
 * @param bucketKey  human-readable generalized key (e.g. "{AGE=30-40, ZIP=100**}")
 * @param rowCount   number of rows in this bucket
 * @param suppressed whether this bucket was suppressed (rowCount &lt; k)
 */
public record BucketStats(String bucketKey, long rowCount, boolean suppressed) {}
