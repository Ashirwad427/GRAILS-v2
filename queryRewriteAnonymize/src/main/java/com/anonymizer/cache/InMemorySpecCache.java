package com.anonymizer.cache;

import com.anonymizer.spi.AnonymizationSpec;
import com.anonymizer.spi.SpecCache;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple thread-safe in-memory implementation of {@link SpecCache} with
 * optional TTL.
 */
public class InMemorySpecCache implements SpecCache {

    private record CacheKey(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion
    ) {}

    private record CacheEntry(AnonymizationSpec spec, long createdAt) {}

    private final Map<CacheKey, CacheEntry> cache = new ConcurrentHashMap<>();
    private final long ttlMs;

    /**
     * @param ttlMs time-to-live in milliseconds (0 for no expiry)
     */
    public InMemorySpecCache(long ttlMs) {
        if (ttlMs < 0) {
            throw new IllegalArgumentException("ttlMs must be >= 0, got " + ttlMs);
        }
        this.ttlMs = ttlMs;
    }

    public InMemorySpecCache() {
        this(0);
    }

    @Override
    public Optional<AnonymizationSpec> get(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion) {
        CacheKey key = buildKey(techniqueId, queryShapeHash, policyCacheKey, schemaVersion);
        CacheEntry entry = cache.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (ttlMs > 0 && System.currentTimeMillis() - entry.createdAt() > ttlMs) {
            cache.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.spec());
    }

    @Override
    public void put(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion,
            AnonymizationSpec spec) {
        Objects.requireNonNull(spec, "spec");
        CacheKey key = buildKey(techniqueId, queryShapeHash, policyCacheKey, schemaVersion);
        cache.put(key, new CacheEntry(spec, System.currentTimeMillis()));
    }

    @Override
    public void invalidate(String schemaVersion) {
        Objects.requireNonNull(schemaVersion, "schemaVersion");
        cache.entrySet().removeIf(e -> schemaVersion.equals(e.getKey().schemaVersion()));
    }

    /** Visible for testing. */
    public int size() {
        return cache.size();
    }

    private CacheKey buildKey(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion) {
        return new CacheKey(
                Objects.requireNonNull(techniqueId, "techniqueId"),
                Objects.requireNonNull(queryShapeHash, "queryShapeHash"),
                Objects.requireNonNull(policyCacheKey, "policyCacheKey"),
                Objects.requireNonNull(schemaVersion, "schemaVersion"));
    }
}
