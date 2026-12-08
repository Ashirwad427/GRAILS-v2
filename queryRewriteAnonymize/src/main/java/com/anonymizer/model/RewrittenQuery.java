package com.anonymizer.model;

import java.util.Map;
import java.util.Objects;

/**
 * Output of rewriting an input query for a given anonymisation technique and middleware.
 *
 * @param anonymizedSql    primary rewritten SQL query that enforces the anonymisation policy
 * @param auxiliaryQueries optional named auxiliary SQL queries (e.g. {@code "metrics"})
 */
public record RewrittenQuery(
        String anonymizedSql,
        Map<String, String> auxiliaryQueries
) {
    public RewrittenQuery {
        Objects.requireNonNull(anonymizedSql, "anonymizedSql");
        auxiliaryQueries = auxiliaryQueries == null ? Map.of() : Map.copyOf(auxiliaryQueries);
    }

    public RewrittenQuery(String anonymizedSql) {
        this(anonymizedSql, Map.of());
    }
}
