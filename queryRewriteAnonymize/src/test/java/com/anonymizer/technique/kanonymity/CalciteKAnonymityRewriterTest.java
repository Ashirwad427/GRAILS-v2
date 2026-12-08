package com.anonymizer.technique.kanonymity;

import com.anonymizer.middleware.calcite.CalciteQueryMiddleware;
import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.model.RewrittenQuery;

import org.apache.calcite.sql.type.SqlTypeName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CalciteKAnonymityRewriterTest {

    private CalciteQueryMiddleware middleware;
    private CalciteKAnonymityRewriter rewriter;

    @BeforeEach
    void setUp() {
        middleware = CalciteQueryMiddleware.builder()
                .addTable("PATIENTS",
                        List.of("ID", "NAME", "AGE", "ZIP"),
                        List.of(SqlTypeName.INTEGER, SqlTypeName.VARCHAR, SqlTypeName.INTEGER, SqlTypeName.VARCHAR),
                        List.of())
                .build();
        rewriter = new CalciteKAnonymityRewriter();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (middleware != null) {
            middleware.close();
        }
    }

    @Test
    void testRewriteWithRangeBuckets() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(5)
                .maxSuppressionRatio(0.15)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(30.0, 60.0))
                        .labels(List.of("YOUNG", "MIDDLE", "SENIOR"))
                        .build())
                .build();

        RewrittenQuery result = rewriter.rewrite("SELECT * FROM PATIENTS", spec, middleware);
        String sql = result.anonymizedSql();
        assertNotNull(sql);
        String upper = sql.toUpperCase();
        assertTrue(upper.contains("CASE"), "Should contain CASE expression for RANGE_BUCKETS: " + sql);
        assertTrue(upper.contains("GROUP BY"), "Should contain GROUP BY: " + sql);
        assertTrue(upper.contains("COUNT(*)"), "Should contain COUNT(*): " + sql);
        assertTrue(upper.contains(">= 5"), "Should enforce HAVING COUNT(*) >= 5: " + sql);
    }

    @Test
    void testRewriteWithPrefixMask() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(3)
                .maxSuppressionRatio(0.2)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(3)
                        .minPrefixLength(1)
                        .maskSuffix("**")
                        .build())
                .build();

        String sql = rewriter.rewrite("SELECT * FROM PATIENTS", spec, middleware).anonymizedSql();
        assertNotNull(sql);
        String upper = sql.toUpperCase();
        assertTrue(upper.contains("SUBSTRING") || upper.contains("||"), "Should contain SUBSTRING or concat: " + sql);
        assertTrue(upper.contains("GROUP BY"), "Should contain GROUP BY: " + sql);
        assertTrue(upper.contains(">= 3"), "Should enforce HAVING COUNT(*) >= 3: " + sql);
    }

    @Test
    void testRewriteWithSuppress() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(4)
                .maxSuppressionRatio(0.1)
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.SUPPRESS)
                        .maskSuffix("XXXXX")
                        .build())
                .build();

        String sql = rewriter.rewrite("SELECT * FROM PATIENTS", spec, middleware).anonymizedSql();
        assertNotNull(sql);
        String upper = sql.toUpperCase();
        assertTrue(upper.contains("XXXXX"), "Should contain mask string: " + sql);
        assertTrue(upper.contains(">= 4"), "Should enforce HAVING COUNT(*) >= 4: " + sql);
    }

    @Test
    void testRewriteForAnalysisDoesNotHaveHavingClause() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(10)
                .maxSuppressionRatio(0.1)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(50.0))
                        .labels(List.of("UNDER_50", "50_PLUS"))
                        .build())
                .build();

        Optional<String> sqlOpt = rewriter.rewriteForAnalysis("SELECT * FROM PATIENTS", spec, middleware);
        assertTrue(sqlOpt.isPresent());
        String sql = sqlOpt.get();
        String upper = sql.toUpperCase();
        assertTrue(upper.contains("GROUP BY"), "Should contain GROUP BY: " + sql);
        assertFalse(upper.contains(">= 10"), "Analysis rewrite should NOT filter out rows < k: " + sql);
    }

    @Test
    void testMissingColumnThrowsException() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(2)
                .addQiRule(new QiRule.Builder()
                        .columnName("NON_EXISTENT")
                        .strategy(QiStrategy.SUPPRESS)
                        .build())
                .build();

        assertThrows(IllegalArgumentException.class, () ->
                rewriter.rewrite("SELECT * FROM PATIENTS", spec, middleware));
    }

    @Test
    void testQiRuleForColumnInTableButNotInQueryOutputThrowsException() {
        KAnonymitySpec spec = new KAnonymitySpec.Builder()
                .k(2)
                .addQiRule(new QiRule.Builder()
                        .columnName("AGE")
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(List.of(30.0))
                        .labels(List.of("<30", "30+"))
                        .build())
                .addQiRule(new QiRule.Builder()
                        .columnName("ZIP")
                        .strategy(QiStrategy.PREFIX_MASK)
                        .prefixLength(2)
                        .maskSuffix("***")
                        .build())
                .build();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                rewriter.rewrite("SELECT AGE FROM PATIENTS", spec, middleware));

        assertTrue(ex.getMessage().contains("ZIP"));
        assertTrue(ex.getMessage().contains("Available columns"));
    }

    @Test
    void testAnalyzeOutputColumnNamesAndTables() {
        QueryAnalysis a1 = middleware.analyze("SELECT AGE FROM PATIENTS");
        assertEquals(List.of("AGE"), a1.outputColumns());
        assertTrue(a1.referencedTables().contains("PATIENTS"));

        QueryAnalysis a2 = middleware.analyze("SELECT ID, AGE, ZIP FROM PATIENTS");
        assertEquals(List.of("ID", "AGE", "ZIP"), a2.outputColumns());
    }
}
