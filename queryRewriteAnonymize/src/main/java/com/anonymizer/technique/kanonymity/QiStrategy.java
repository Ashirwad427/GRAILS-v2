package com.anonymizer.technique.kanonymity;

/**
 * Enumeration of quasi-identifier generalization strategies for k-anonymity.
 *
 * <ul>
 *   <li>{@link #RANGE_BUCKETS} – generalizes numeric values into ordered, labeled ranges.</li>
 *   <li>{@link #PREFIX_MASK} – keeps a prefix of a string column and masks the remainder.</li>
 *   <li>{@link #SUPPRESS} – replaces the column value entirely with a fixed mask (full suppression).</li>
 * </ul>
 */
public enum QiStrategy {
    /** Generalize a numeric column into labelled range buckets. */
    RANGE_BUCKETS,

    /** Keep a prefix of a string column and mask the rest. */
    PREFIX_MASK,

    /** Fully suppress (mask) the column value. */
    SUPPRESS
}
