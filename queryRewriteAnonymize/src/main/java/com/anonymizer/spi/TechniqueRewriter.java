package com.anonymizer.spi;

import com.anonymizer.model.RewrittenQuery;

import java.util.Optional;

/**
 * Middleware-aware query rewriter for a specific {@link AnonymizationSpec}
 * type.
 *
 * <p>Implementations target either a specific middleware (e.g. {@code "calcite"})
 * or {@link #ANY_MIDDLEWARE} ({@code "*"}) for portable SQL rewriters.</p>
 *
 * @param <S> the technique-specific spec type
 */
public interface TechniqueRewriter<S extends AnonymizationSpec> {

    /** Wildcard middleware ID indicating a middleware-agnostic SQL rewriter. */
    String ANY_MIDDLEWARE = "*";

    /** Identifier of the anonymisation technique this rewriter implements. */
    String techniqueId();

    /**
     * Identifier of the middleware this rewriter targets, or
     * {@link #ANY_MIDDLEWARE} if portable across middlewares.
     */
    String middlewareId();

    /** Concrete spec class handled by this rewriter. */
    Class<S> specType();

    /**
     * Rewrites {@code originalSql} according to {@code spec} using the
     * capabilities of {@code middleware}.
     */
    RewrittenQuery rewrite(String originalSql, S spec, QueryMiddleware middleware);

    /**
     * Optional analysis/metrics query rewrite (e.g. pre-suppression group
     * cardinality summary) for inspection or diagnostics.
     */
    default Optional<String> rewriteForAnalysis(String originalSql, S spec, QueryMiddleware middleware) {
        return Optional.empty();
    }
}
