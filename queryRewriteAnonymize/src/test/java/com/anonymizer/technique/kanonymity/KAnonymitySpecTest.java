package com.anonymizer.technique.kanonymity;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KAnonymitySpecTest {

    @Test
    void kMustBeAtLeast2() {
        assertThrows(IllegalArgumentException.class, () ->
                new KAnonymitySpec.Builder().k(1).build());
    }

    @Test
    void validSpecCreation() {
        QiRule ageRule = new QiRule.Builder()
                .columnName("AGE")
                .strategy(QiStrategy.RANGE_BUCKETS)
                .bounds(List.of(20.0, 40.0, 60.0))
                .labels(List.of("<20", "20-40", "40-60", "60+"))
                .build();

        QiRule zipRule = new QiRule.Builder()
                .columnName("ZIP")
                .strategy(QiStrategy.PREFIX_MASK)
                .prefixLength(3)
                .minPrefixLength(1)
                .maskSuffix("**")
                .build();

        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(5)
                .maxSuppressionRatio(0.1)
                .addQiRule(ageRule)
                .addQiRule(zipRule)
                .build();

        assertEquals(KAnonymityTechnique.ID, spec.techniqueId());
        assertEquals("k=5|maxSR=0.1", spec.policyCacheKey());
        assertEquals(5, spec.k());
        assertEquals(0.1, spec.maxSuppressionRatio());
        assertEquals(2, spec.qiRules().size());
        assertEquals("AGE", spec.qiRules().get(0).columnName());
        assertEquals(QiStrategy.RANGE_BUCKETS, spec.qiRules().get(0).strategy());
    }

    @Test
    void suppressionConfigValidation() {
        assertThrows(IllegalArgumentException.class, () -> new SuppressionConfig(-0.1));
        assertThrows(IllegalArgumentException.class, () -> new SuppressionConfig(1.1));
        assertDoesNotThrow(() -> new SuppressionConfig(0.0));
        assertDoesNotThrow(() -> new SuppressionConfig(1.0));
    }
}
