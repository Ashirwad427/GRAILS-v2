package com.anonymizer.technique.kanonymity;

import java.util.*;

/**
 * Validates {@link KAnonymitySpec} instances against schema metadata, query
 * output columns, structural invariants, and monotonic coarsening rules.
 */
public final class KAnonymityValidator {

    private KAnonymityValidator() {}

    /**
     * Validates the spec structurally and optionally against a column-type map.
     *
     * @param spec         the spec to validate
     * @param tableColumns map of column name (upper-case) to SQL type name, or null/empty to skip schema checks
     * @return list of validation error messages (empty if valid)
     */
    public static List<String> validate(KAnonymitySpec spec, Map<String, String> tableColumns) {
        List<String> errors = new ArrayList<>();

        if (spec.k() < 2) {
            errors.add("k must be >= 2, got " + spec.k());
        }

        for (QiRule rule : spec.qiRules()) {
            String col = rule.columnName();

            if (tableColumns != null && !tableColumns.isEmpty()) {
                String colUpper = col.toUpperCase(Locale.ROOT);
                if (!tableColumns.containsKey(colUpper)) {
                    errors.add("Column '" + col + "' not found in schema");
                    continue;
                }
                String sqlType = tableColumns.get(colUpper);
                if (rule.strategy() == QiStrategy.RANGE_BUCKETS && !isNumericType(sqlType)) {
                    errors.add("RANGE_BUCKETS strategy requires numeric column, but '"
                            + col + "' is " + sqlType);
                }
            }

            switch (rule.strategy()) {
                case RANGE_BUCKETS -> {
                    if (rule.bounds().isEmpty()) {
                        errors.add("RANGE_BUCKETS for '" + col + "': bounds must not be empty");
                    }
                    if (rule.labels().size() != rule.bounds().size() + 1) {
                        errors.add("RANGE_BUCKETS for '" + col + "': labels.size() ("
                                + rule.labels().size() + ") must be bounds.size() + 1 ("
                                + (rule.bounds().size() + 1) + ")");
                    }
                    for (int i = 1; i < rule.bounds().size(); i++) {
                        if (rule.bounds().get(i) <= rule.bounds().get(i - 1)) {
                            errors.add("RANGE_BUCKETS for '" + col
                                    + "': bounds must be strictly ascending at index " + i);
                        }
                    }
                }
                case PREFIX_MASK -> {
                    if (rule.prefixLength() < 0) {
                        errors.add("PREFIX_MASK for '" + col + "': prefixLength must be >= 0");
                    }
                    if (rule.minPrefixLength() < 0) {
                        errors.add("PREFIX_MASK for '" + col + "': minPrefixLength must be >= 0");
                    }
                    if (rule.prefixLength() < rule.minPrefixLength()) {
                        errors.add("PREFIX_MASK for '" + col + "': prefixLength ("
                                + rule.prefixLength() + ") < minPrefixLength ("
                                + rule.minPrefixLength() + ")");
                    }
                }
                case SUPPRESS -> {
                    // No additional structural checks needed
                }
            }
        }

        return errors;
    }

    /**
     * Validates that all QI rules in the spec refer to columns present in the
     * query's output.
     */
    public static List<String> validateQueryColumns(
            KAnonymitySpec spec, Collection<String> queryOutputColumns) {
        List<String> errors = new ArrayList<>();
        if (queryOutputColumns == null || queryOutputColumns.isEmpty()) {
            return errors;
        }

        Set<String> available = new HashSet<>();
        for (String c : queryOutputColumns) {
            available.add(c.toUpperCase(Locale.ROOT));
        }

        for (QiRule rule : spec.qiRules()) {
            String col = rule.columnName();
            if (!available.contains(col.toUpperCase(Locale.ROOT))) {
                errors.add("QI rule column '" + col + "' is not present in query output. "
                        + "Available columns: " + queryOutputColumns
                        + ". QI rules must refer to columns present in the query output, "
                        + "even if they exist in the underlying table.");
            }
        }
        return errors;
    }

    /**
     * Checks whether {@code next} is monotonically coarser than {@code previous}.
     */
    public static boolean isCoarserThan(KAnonymitySpec previous, KAnonymitySpec next) {
        if (next.k() < previous.k()) return false;
        if (next.maxSuppressionRatio() < previous.maxSuppressionRatio()) return false;

        Map<String, QiRule> prevRules = new LinkedHashMap<>();
        for (QiRule r : previous.qiRules()) {
            prevRules.put(r.columnName().toUpperCase(Locale.ROOT), r);
        }

        for (QiRule nextRule : next.qiRules()) {
            String key = nextRule.columnName().toUpperCase(Locale.ROOT);
            QiRule prevRule = prevRules.get(key);
            if (prevRule == null) {
                continue;
            }

            if (nextRule.strategy() == QiStrategy.SUPPRESS && prevRule.strategy() != QiStrategy.SUPPRESS) {
                continue;
            }

            if (nextRule.strategy() != prevRule.strategy()) {
                return false;
            }

            switch (nextRule.strategy()) {
                case RANGE_BUCKETS -> {
                    if (nextRule.bounds().size() > prevRule.bounds().size()) return false;
                }
                case PREFIX_MASK -> {
                    if (nextRule.prefixLength() > prevRule.prefixLength()) return false;
                }
                case SUPPRESS -> {
                    // Equal coarseness
                }
            }
        }

        return true;
    }

    private static boolean isNumericType(String sqlType) {
        if (sqlType == null) return false;
        String upper = sqlType.toUpperCase(Locale.ROOT);
        return upper.contains("INT") || upper.contains("DOUBLE") || upper.contains("FLOAT")
                || upper.contains("DECIMAL") || upper.contains("NUMERIC")
                || upper.contains("REAL") || upper.contains("BIGINT")
                || upper.contains("SMALLINT") || upper.contains("TINYINT");
    }
}
