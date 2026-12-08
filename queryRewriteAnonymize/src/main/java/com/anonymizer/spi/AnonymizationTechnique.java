package com.anonymizer.spi;

import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.model.RewrittenQuery;

import java.util.List;
import java.util.Optional;

/**
 * Defines an anonymisation technique (such as k-anonymity, l-diversity,
 * differential privacy, or column masking) independently of the underlying
 * query middleware and execution orchestrator.
 *
 * <p>Each technique owns:</p>
 * <ul>
 *   <li>Its prerequisite specification model ({@code S})</li>
 *   <li>Spec validation against query output and schema metadata</li>
 *   <li>Evaluation of rewritten queries on a {@link QueryMiddleware}</li>
 *   <li>Optional reactive refinement/adaptation ({@link #supportsRefinement()})</li>
 * </ul>
 *
 * @param <S> technique-specific specification type
 * @param <E> technique-specific evaluation type
 */
public interface AnonymizationTechnique<S extends AnonymizationSpec, E extends TechniqueEvaluation> {

    /** Unique technique identifier matching {@link AnonymizationSpec#techniqueId()}. */
    String id();

    /** Concrete {@link AnonymizationSpec} class required by this technique. */
    Class<S> specType();

    /**
     * Validates {@code spec} structurally, against {@code queryAnalysis}, and
     * optionally against {@code schemaCatalog}.
     *
     * @return list of validation error messages (empty when valid)
     */
    List<String> validateSpec(S spec, QueryAnalysis queryAnalysis, SchemaCatalog schemaCatalog);

    /**
     * Validates a candidate spec proposed during reactive refinement, including
     * technique-specific monotonic/safety transition checks against
     * {@code previousSpec}.
     *
     * @return list of error messages (empty when valid)
     */
    default List<String> validateRefinement(
            S previousSpec,
            S candidateSpec,
            QueryAnalysis queryAnalysis,
            SchemaCatalog schemaCatalog) {
        return validateSpec(candidateSpec, queryAnalysis, schemaCatalog);
    }

    /**
     * Executes and evaluates the rewritten query using {@code middleware}.
     */
    E evaluate(String originalSql, RewrittenQuery rewrittenQuery, S spec, QueryMiddleware middleware);

    /**
     * Whether this technique supports iterative reactive refinement when
     * {@link TechniqueEvaluation#isSatisfied()} is {@code false}.
     */
    default boolean supportsRefinement() {
        return false;
    }

    /**
     * Proposes a refined specification given the current evaluation context.
     * Invoked only when {@link #supportsRefinement()} returns {@code true}.
     */
    default Optional<S> proposeRefinement(RefinementContext<S, E> context) {
        return Optional.empty();
    }

    /**
     * Compares two evaluations and returns {@code true} if {@code candidate} is
     * at least as good as {@code currentBest}.
     */
    default boolean isBetterOrEqual(E candidate, E currentBest) {
        return candidate.lossScore() <= currentBest.lossScore();
    }
}
