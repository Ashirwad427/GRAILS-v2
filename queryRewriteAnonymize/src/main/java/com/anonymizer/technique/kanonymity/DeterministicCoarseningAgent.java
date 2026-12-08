package com.anonymizer.technique.kanonymity;

import com.anonymizer.spi.RefinementAgent;
import com.anonymizer.spi.RefinementContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Deterministic {@link RefinementAgent} for k-anonymity that applies heuristic
 * monotonic coarsening: halves {@code RANGE_BUCKETS} bounds, decrements
 * {@code PREFIX_MASK} prefix length by 1, or escalates to {@code SUPPRESS}.
 */
public class DeterministicCoarseningAgent
        implements RefinementAgent<KAnonymitySpec, KAnonymityEvaluation> {

    private static final Logger LOG = LoggerFactory.getLogger(DeterministicCoarseningAgent.class);

    @Override
    public Optional<KAnonymitySpec> proposeRefinement(
            RefinementContext<KAnonymitySpec, KAnonymityEvaluation> context) {
        KAnonymitySpec currentSpec = context.currentSpec();
        double currentSuppressionRatio = context.currentEvaluation().suppressionRatio();

        LOG.info("Proposing coarser spec: current suppressionRatio={}", currentSuppressionRatio);

        List<QiRule> coarsenedRules = new ArrayList<>();
        boolean anyChange = false;

        for (QiRule rule : currentSpec.qiRules()) {
            QiRule coarsened = coarsenRule(rule);
            if (!coarsened.equals(rule)) {
                anyChange = true;
            }
            coarsenedRules.add(coarsened);
        }

        if (!anyChange) {
            LOG.info("No further coarsening possible for any rule");
            return Optional.empty();
        }

        KAnonymitySpec newSpec = new KAnonymitySpec.Builder()
                .k(currentSpec.k())
                .maxSuppressionRatio(currentSpec.maxSuppressionRatio())
                .qiRules(coarsenedRules)
                .build();

        return Optional.of(newSpec);
    }

    private QiRule coarsenRule(QiRule rule) {
        return switch (rule.strategy()) {
            case RANGE_BUCKETS -> {
                List<Double> bounds = rule.bounds();
                if (bounds.size() <= 1) {
                    yield new QiRule.Builder()
                            .columnName(rule.columnName())
                            .strategy(QiStrategy.SUPPRESS)
                            .maskSuffix(rule.maskSuffix())
                            .build();
                }

                List<Double> newBounds = new ArrayList<>();
                for (int i = 1; i < bounds.size(); i += 2) {
                    newBounds.add(bounds.get(i));
                }
                if (newBounds.isEmpty()) {
                    newBounds.add(bounds.get(bounds.size() - 1));
                }

                List<String> newLabels = buildLabelsFromBounds(newBounds);

                yield new QiRule.Builder()
                        .columnName(rule.columnName())
                        .strategy(QiStrategy.RANGE_BUCKETS)
                        .bounds(newBounds)
                        .labels(newLabels)
                        .maskSuffix(rule.maskSuffix())
                        .build();
            }

            case PREFIX_MASK -> {
                int newPrefixLen = rule.prefixLength() - 1;
                if (newPrefixLen < rule.minPrefixLength()) {
                    yield new QiRule.Builder()
                            .columnName(rule.columnName())
                            .strategy(QiStrategy.SUPPRESS)
                            .maskSuffix(rule.maskSuffix())
                            .build();
                }
                yield rule.toBuilder()
                        .prefixLength(newPrefixLen)
                        .build();
            }

            case SUPPRESS -> rule;
        };
    }

    /**
     * Builds human-readable labels dynamically from sorted bounds.
     * For bounds [45]: produces ["&lt;45", "45+"].
     * For bounds [30, 60]: produces ["&lt;30", "30-60", "60+"].
     */
    public static List<String> buildLabelsFromBounds(List<Double> bounds) {
        List<String> labels = new ArrayList<>();
        if (bounds.isEmpty()) {
            labels.add("ALL");
            return labels;
        }

        labels.add("<" + formatBound(bounds.get(0)));
        for (int i = 1; i < bounds.size(); i++) {
            labels.add(formatBound(bounds.get(i - 1)) + "-" + formatBound(bounds.get(i)));
        }
        labels.add(formatBound(bounds.get(bounds.size() - 1)) + "+");
        return labels;
    }

    private static String formatBound(double val) {
        if (val == Math.floor(val) && !Double.isInfinite(val)) {
            return String.valueOf((long) val);
        }
        return String.valueOf(val);
    }
}
