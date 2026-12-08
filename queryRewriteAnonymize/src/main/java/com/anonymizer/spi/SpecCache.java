package com.anonymizer.spi;

import java.util.Optional;

/**
 * Cache for winning {@link AnonymizationSpec} instances keyed by
 * {@code (techniqueId, queryShapeHash, policyCacheKey, schemaVersion)}.
 */
public interface SpecCache {

    /**
     * Look up a cached winning spec.
     *
     * @param techniqueId    anonymisation technique identifier
     * @param queryShapeHash hash of the normalized query shape
     * @param policyCacheKey technique policy scope key
     * @param schemaVersion  schema version for invalidation
     * @return cached spec if present and not expired
     */
    Optional<AnonymizationSpec> get(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion);

    /**
     * Store a winning spec.
     *
     * @param techniqueId    anonymisation technique identifier
     * @param queryShapeHash hash of the normalized query shape
     * @param policyCacheKey technique policy scope key
     * @param schemaVersion  schema version
     * @param spec           the winning spec to cache
     */
    void put(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion,
            AnonymizationSpec spec);

    /**
     * Invalidate all entries for the given schema version.
     */
    void invalidate(String schemaVersion);
}
