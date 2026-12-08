package com.anonymizer.technique.kanonymity;

import com.anonymizer.spi.AnonymizationSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Prerequisite specification for enforcing k-anonymity on a query.
 *
 * <p>Immutable. Contains {@code k}, the suppression budget, and the per-column
 * {@link QiRule} list defining how quasi-identifiers are generalized.</p>
 */
public final class KAnonymitySpec implements AnonymizationSpec {

    private final int k;
    private final SuppressionConfig suppressionConfig;
    private final List<QiRule> qiRules;

    private KAnonymitySpec(Builder b) {
        if (b.k < 2) {
            throw new IllegalArgumentException("k must be >= 2, got " + b.k);
        }
        this.k = b.k;
        this.suppressionConfig = Objects.requireNonNull(b.suppressionConfig, "suppressionConfig");
        this.qiRules = List.copyOf(Objects.requireNonNull(b.qiRules, "qiRules"));
    }

    @Override
    public String techniqueId() {
        return KAnonymityTechnique.ID;
    }

    @Override
    public String policyCacheKey() {
        return "k=" + k + "|maxSR=" + suppressionConfig.maxSuppressionRatio();
    }

    public int k() { return k; }
    public SuppressionConfig suppressionConfig() { return suppressionConfig; }
    public List<QiRule> qiRules() { return qiRules; }
    public double maxSuppressionRatio() { return suppressionConfig.maxSuppressionRatio(); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof KAnonymitySpec s)) return false;
        return k == s.k && suppressionConfig.equals(s.suppressionConfig) && qiRules.equals(s.qiRules);
    }

    @Override
    public int hashCode() {
        return Objects.hash(k, suppressionConfig, qiRules);
    }

    @Override
    public String toString() {
        return "KAnonymitySpec{k=" + k + ", maxSuppression=" + suppressionConfig.maxSuppressionRatio()
                + ", rules=" + qiRules + "}";
    }

    public static final class Builder {
        private int k = 2;
        private SuppressionConfig suppressionConfig = new SuppressionConfig(0.1);
        private List<QiRule> qiRules = new ArrayList<>();

        public Builder k(int v) { this.k = v; return this; }
        public Builder suppressionConfig(SuppressionConfig v) { this.suppressionConfig = v; return this; }
        public Builder maxSuppressionRatio(double v) { this.suppressionConfig = new SuppressionConfig(v); return this; }
        public Builder qiRules(List<QiRule> v) { this.qiRules = new ArrayList<>(v); return this; }
        public Builder addQiRule(QiRule r) { this.qiRules.add(r); return this; }
        public KAnonymitySpec build() { return new KAnonymitySpec(this); }
    }
}
