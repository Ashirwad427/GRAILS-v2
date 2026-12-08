package com.anonymizer.cache;

import com.anonymizer.technique.kanonymity.KAnonymitySpec;
import com.anonymizer.technique.kanonymity.QiRule;
import com.anonymizer.technique.kanonymity.QiStrategy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class InMemorySpecCacheTest {

    @Test
    void putAndGet() {
        InMemorySpecCache cache = new InMemorySpecCache();
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();

        cache.put(spec.techniqueId(), "hash1", spec.policyCacheKey(), "v1", spec);

        assertTrue(cache.get("k-anonymity", "hash1", spec.policyCacheKey(), "v1").isPresent());
        assertEquals(spec, cache.get("k-anonymity", "hash1", spec.policyCacheKey(), "v1").get());
    }

    @Test
    void missOnDifferentKey() {
        InMemorySpecCache cache = new InMemorySpecCache();
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();

        cache.put("k-anonymity", "hash1", "k=3|maxSR=0.1", "v1", spec);

        assertTrue(cache.get("other-tech", "hash1", "k=3|maxSR=0.1", "v1").isEmpty());
        assertTrue(cache.get("k-anonymity", "hash1", "k=5|maxSR=0.1", "v1").isEmpty());
        assertTrue(cache.get("k-anonymity", "hash2", "k=3|maxSR=0.1", "v1").isEmpty());
        assertTrue(cache.get("k-anonymity", "hash1", "k=3|maxSR=0.1", "v2").isEmpty());
    }

    @Test
    void invalidateRemovesEntriesForSchemaVersion() {
        InMemorySpecCache cache = new InMemorySpecCache();
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .addQiRule(new QiRule.Builder()
                        .columnName("X")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();

        cache.put("k-anonymity", "h1", "k=3", "v1", spec);
        cache.put("k-anonymity", "h2", "k=3", "v1", spec);
        cache.put("k-anonymity", "h3", "k=3", "v2", spec);

        cache.invalidate("v1");
        assertTrue(cache.get("k-anonymity", "h1", "k=3", "v1").isEmpty());
        assertTrue(cache.get("k-anonymity", "h2", "k=3", "v1").isEmpty());
        assertTrue(cache.get("k-anonymity", "h3", "k=3", "v2").isPresent());
    }
}
