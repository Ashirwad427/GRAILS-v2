package com.anonymizer.spi;

import com.anonymizer.model.QueryAnalysis;

import java.util.List;

/**
 * Context passed to a {@link RefinementAgent} when proposing a refined
 * {@link AnonymizationSpec}.
 *
 * @param currentSpec       spec that failed to satisfy policy/utility targets
 * @param currentEvaluation evaluation produced by {@code currentSpec}
 * @param stepHistory       specs attempted so far in this execution
 * @param queryAnalysis     metadata of the original query
 * @param <S>               technique-specific spec type
 * @param <E>               technique-specific evaluation type
 */
public record RefinementContext<S extends AnonymizationSpec, E extends TechniqueEvaluation>(
        S currentSpec,
        E currentEvaluation,
        List<S> stepHistory,
        QueryAnalysis queryAnalysis
) {
    public RefinementContext {
        stepHistory = stepHistory == null ? List.of() : List.copyOf(stepHistory);
    }
}
