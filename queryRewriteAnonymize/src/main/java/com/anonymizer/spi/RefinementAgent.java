package com.anonymizer.spi;

import java.util.Optional;

/**
 * Strategy or agent (deterministic heuristic, rule engine, or LLM-backed) that
 * proposes a refined {@link AnonymizationSpec} when the current evaluation does
 * not satisfy the technique's target criteria.
 *
 * @param <S> technique-specific spec type
 * @param <E> technique-specific evaluation type
 */
@FunctionalInterface
public interface RefinementAgent<S extends AnonymizationSpec, E extends TechniqueEvaluation> {

    /**
     * Propose a refined spec, or {@link Optional#empty()} when no further
     * refinement is possible.
     */
    Optional<S> proposeRefinement(RefinementContext<S, E> context);
}
