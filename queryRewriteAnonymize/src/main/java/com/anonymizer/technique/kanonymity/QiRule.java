package com.anonymizer.technique.kanonymity;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Defines the generalization rule for a single quasi-identifier column in
 * k-anonymity.
 *
 * <p>Instances are immutable value objects. The interpretation of fields depends
 * on the {@link QiStrategy}:</p>
 * <ul>
 *   <li><b>RANGE_BUCKETS</b>: {@code bounds} (sorted ascending, length N) and
 *       {@code labels} (length N+1) define half-open intervals.</li>
 *   <li><b>PREFIX_MASK</b>: {@code prefixLength} chars are kept; the rest is
 *       replaced by {@code maskSuffix}. {@code minPrefixLength} sets the floor
 *       for coarsening.</li>
 *   <li><b>SUPPRESS</b>: the column is replaced with {@code maskSuffix}.</li>
 * </ul>
 */
public final class QiRule {

    private final String columnName;
    private final QiStrategy strategy;
    private final List<Double> bounds;
    private final List<String> labels;
    private final int prefixLength;
    private final int minPrefixLength;
    private final String maskSuffix;

    private QiRule(Builder b) {
        this.columnName = Objects.requireNonNull(b.columnName, "columnName");
        this.strategy = Objects.requireNonNull(b.strategy, "strategy");
        this.bounds = b.bounds == null ? List.of() : List.copyOf(b.bounds);
        this.labels = b.labels == null ? List.of() : List.copyOf(b.labels);
        this.prefixLength = b.prefixLength;
        this.minPrefixLength = b.minPrefixLength;
        this.maskSuffix = b.maskSuffix == null ? "***" : b.maskSuffix;
    }

    public String columnName() { return columnName; }
    public QiStrategy strategy() { return strategy; }
    public List<Double> bounds() { return bounds; }
    public List<String> labels() { return labels; }
    public int prefixLength() { return prefixLength; }
    public int minPrefixLength() { return minPrefixLength; }
    public String maskSuffix() { return maskSuffix; }

    /**
     * Returns a new {@link Builder} pre-populated with this rule's values,
     * useful for creating coarsened variants.
     */
    public Builder toBuilder() {
        Builder b = new Builder();
        b.columnName = this.columnName;
        b.strategy = this.strategy;
        b.bounds = this.bounds.isEmpty() ? null : new ArrayList<>(this.bounds);
        b.labels = this.labels.isEmpty() ? null : new ArrayList<>(this.labels);
        b.prefixLength = this.prefixLength;
        b.minPrefixLength = this.minPrefixLength;
        b.maskSuffix = this.maskSuffix;
        return b;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof QiRule r)) return false;
        return prefixLength == r.prefixLength
                && minPrefixLength == r.minPrefixLength
                && columnName.equals(r.columnName)
                && strategy == r.strategy
                && bounds.equals(r.bounds)
                && labels.equals(r.labels)
                && maskSuffix.equals(r.maskSuffix);
    }

    @Override
    public int hashCode() {
        return Objects.hash(columnName, strategy, bounds, labels, prefixLength, minPrefixLength, maskSuffix);
    }

    @Override
    public String toString() {
        return "QiRule{col=" + columnName + ", strategy=" + strategy
                + (strategy == QiStrategy.RANGE_BUCKETS ? ", bounds=" + bounds + ", labels=" + labels : "")
                + (strategy == QiStrategy.PREFIX_MASK ? ", prefixLen=" + prefixLength + ", minPrefixLen=" + minPrefixLength : "")
                + ", mask=" + maskSuffix + "}";
    }

    public static final class Builder {
        private String columnName;
        private QiStrategy strategy;
        private List<Double> bounds;
        private List<String> labels;
        private int prefixLength = 3;
        private int minPrefixLength = 1;
        private String maskSuffix;

        public Builder columnName(String v) { this.columnName = v; return this; }
        public Builder strategy(QiStrategy v) { this.strategy = v; return this; }
        public Builder bounds(List<Double> v) { this.bounds = v; return this; }
        public Builder labels(List<String> v) { this.labels = v; return this; }
        public Builder prefixLength(int v) { this.prefixLength = v; return this; }
        public Builder minPrefixLength(int v) { this.minPrefixLength = v; return this; }
        public Builder maskSuffix(String v) { this.maskSuffix = v; return this; }
        public QiRule build() { return new QiRule(this); }
    }
}
