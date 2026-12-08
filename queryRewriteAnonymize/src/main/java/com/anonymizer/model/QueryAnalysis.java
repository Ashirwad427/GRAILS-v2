package com.anonymizer.model;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Middleware-neutral metadata extracted by analyzing an input query.
 *
 * @param outputColumns     ordered list of column names projected by the query
 * @param outputColumnTypes map of column name (upper-case) to SQL type name (best-effort)
 * @param referencedTables  table names referenced by the query
 * @param queryShapeHash    stable hash of the query shape for caching
 */
public record QueryAnalysis(
        List<String> outputColumns,
        Map<String, String> outputColumnTypes,
        Set<String> referencedTables,
        String queryShapeHash
) {
    public QueryAnalysis {
        outputColumns = outputColumns == null ? List.of() : List.copyOf(outputColumns);
        outputColumnTypes = outputColumnTypes == null ? Map.of() : Map.copyOf(outputColumnTypes);
        referencedTables = referencedTables == null ? Set.of() : Set.copyOf(referencedTables);
        Objects.requireNonNull(queryShapeHash, "queryShapeHash");
    }

    /**
     * Computes a stable SHA-256 prefix hash of normalized SQL whitespace/casing.
     */
    public static String computeDefaultShapeHash(String sql) {
        Objects.requireNonNull(sql, "sql");
        try {
            String normalized = sql.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", hash[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(sql.hashCode());
        }
    }
}
