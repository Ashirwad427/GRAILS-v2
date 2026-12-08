package com.anonymizer.technique.kanonymity;

import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.model.RewrittenQuery;
import com.anonymizer.spi.*;

import java.util.*;

/**
 * K-anonymity {@link AnonymizationTechnique} implementation.
 *
 * <p>Encapsulates k-anonymity spec validation (query columns, schema types,
 * structural invariants, monotonic coarsening), suppression-ratio evaluation,
 * and reactive coarsening via an injected {@link RefinementAgent}.</p>
 */
public class KAnonymityTechnique
        implements AnonymizationTechnique<KAnonymitySpec, KAnonymityEvaluation> {

    public static final String ID = "k-anonymity";

    private final RefinementAgent<KAnonymitySpec, KAnonymityEvaluation> refinementAgent;

    public KAnonymityTechnique() {
        this(new DeterministicCoarseningAgent());
    }

    public KAnonymityTechnique(
            RefinementAgent<KAnonymitySpec, KAnonymityEvaluation> refinementAgent) {
        this.refinementAgent = Objects.requireNonNull(refinementAgent, "refinementAgent");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Class<KAnonymitySpec> specType() {
        return KAnonymitySpec.class;
    }

    @Override
    public List<String> validateSpec(
            KAnonymitySpec spec,
            QueryAnalysis queryAnalysis,
            SchemaCatalog schemaCatalog) {
        List<String> errors = new ArrayList<>();

        if (queryAnalysis != null && !queryAnalysis.outputColumns().isEmpty()) {
            errors.addAll(KAnonymityValidator.validateQueryColumns(spec, queryAnalysis.outputColumns()));
        }

        Map<String, String> resolvedColumns = resolveColumnTypes(queryAnalysis, schemaCatalog);
        errors.addAll(KAnonymityValidator.validate(spec, resolvedColumns));
        return errors;
    }

    @Override
    public List<String> validateRefinement(
            KAnonymitySpec previousSpec,
            KAnonymitySpec candidateSpec,
            QueryAnalysis queryAnalysis,
            SchemaCatalog schemaCatalog) {
        List<String> errors = new ArrayList<>();
        if (!KAnonymityValidator.isCoarserThan(previousSpec, candidateSpec)) {
            errors.add("Proposed spec is NOT monotonically coarser than current spec");
            return errors;
        }
        errors.addAll(validateSpec(candidateSpec, queryAnalysis, schemaCatalog));
        return errors;
    }

    @Override
    public KAnonymityEvaluation evaluate(
            String originalSql,
            RewrittenQuery rewrittenQuery,
            KAnonymitySpec spec,
            QueryMiddleware middleware) {

        List<Map<String, Object>> retainedRowsList =
                middleware.executeQuery(rewrittenQuery.anonymizedSql());
        long totalEligibleRows = middleware.countRows(originalSql);

        long retainedRows = 0;
        boolean hasEqCount = !retainedRowsList.isEmpty()
                && findCaseInsensitive(retainedRowsList.get(0), "eq_count") != null;
        List<BucketStats> bucketStats = new ArrayList<>();

        if (hasEqCount) {
            for (Map<String, Object> row : retainedRowsList) {
                Object countObj = findCaseInsensitive(row, "eq_count");
                long count = countObj instanceof Number n ? n.longValue() : 0L;
                retainedRows += count;
                bucketStats.add(new BucketStats(row.toString(), count, false));
            }
        } else {
            retainedRows = retainedRowsList.size();
            Map<String, Long> groupCounts = new LinkedHashMap<>();
            for (Map<String, Object> row : retainedRowsList) {
                Map<String, Object> qiVals = new LinkedHashMap<>();
                for (QiRule rule : spec.qiRules()) {
                    qiVals.put(rule.columnName(), findCaseInsensitive(row, rule.columnName()));
                }
                String key = qiVals.toString();
                groupCounts.put(key, groupCounts.getOrDefault(key, 0L) + 1L);
            }
            for (Map.Entry<String, Long> entry : groupCounts.entrySet()) {
                bucketStats.add(new BucketStats(entry.getKey(), entry.getValue(), false));
            }
            if (totalEligibleRows > retainedRows) {
                bucketStats.add(new BucketStats(
                        "SUPPRESSED_ROWS", totalEligibleRows - retainedRows, true));
            }
        }

        return new KAnonymityEvaluation(
                totalEligibleRows,
                retainedRows,
                spec.maxSuppressionRatio(),
                bucketStats,
                retainedRowsList);
    }

    @Override
    public boolean supportsRefinement() {
        return true;
    }

    @Override
    public Optional<KAnonymitySpec> proposeRefinement(
            RefinementContext<KAnonymitySpec, KAnonymityEvaluation> context) {
        return refinementAgent.proposeRefinement(context);
    }

    private Map<String, String> resolveColumnTypes(
            QueryAnalysis queryAnalysis, SchemaCatalog schemaCatalog) {
        Map<String, String> resolved = new LinkedHashMap<>();
        if (queryAnalysis != null) {
            for (Map.Entry<String, String> entry : queryAnalysis.outputColumnTypes().entrySet()) {
                resolved.put(entry.getKey().toUpperCase(Locale.ROOT), entry.getValue());
            }
            if (schemaCatalog != null) {
                for (String table : queryAnalysis.referencedTables()) {
                    Map<String, String> tableSchema = schemaCatalog.getTableSchema("", table);
                    if (tableSchema != null) {
                        for (Map.Entry<String, String> col : tableSchema.entrySet()) {
                            resolved.putIfAbsent(col.getKey().toUpperCase(Locale.ROOT), col.getValue());
                        }
                    }
                }
            }
        }
        return resolved;
    }

    private static Object findCaseInsensitive(Map<String, Object> map, String key) {
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
