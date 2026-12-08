package com.anonymizer.spi;

/**
 * Base contract for technique-specific anonymisation specifications (prerequisite
 * policies, thresholds, and column rules).
 *
 * <p>Each anonymisation technique defines its own concrete implementation
 * carrying the prerequisite configuration it requires (for example, {@code k},
 * quasi-identifier rules, and suppression budgets for k-anonymity).</p>
 */
public interface AnonymizationSpec {

    /**
     * Unique identifier of the anonymisation technique this spec configures
     * (e.g. {@code "k-anonymity"}).
     */
    String techniqueId();

    /**
     * Returns a deterministic scope key representing the invariant policy
     * constraints used as part of the spec cache key.
     *
     * <p>Two specs that share the same query shape, schema version, and
     * {@code policyCacheKey} may reuse a previously cached winning spec.</p>
     */
    String policyCacheKey();
}
