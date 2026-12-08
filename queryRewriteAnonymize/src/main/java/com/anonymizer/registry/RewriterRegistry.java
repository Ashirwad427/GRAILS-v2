package com.anonymizer.registry;

import com.anonymizer.spi.AnonymizationSpec;
import com.anonymizer.spi.TechniqueRewriter;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry mapping {@code (techniqueId, middlewareId)} pairs to
 * {@link TechniqueRewriter} implementations, with fallback support for
 * portable {@link TechniqueRewriter#ANY_MIDDLEWARE} rewriters.
 */
public final class RewriterRegistry {

    private record Key(String techniqueId, String middlewareId) {}

    private final Map<Key, TechniqueRewriter<?>> rewriters = new ConcurrentHashMap<>();

    public RewriterRegistry register(TechniqueRewriter<?> rewriter) {
        Objects.requireNonNull(rewriter, "rewriter");
        rewriters.put(new Key(rewriter.techniqueId(), rewriter.middlewareId()), rewriter);
        return this;
    }

    @SuppressWarnings("unchecked")
    public <S extends AnonymizationSpec> Optional<TechniqueRewriter<S>> find(
            String techniqueId, String middlewareId, Class<S> specType) {
        Objects.requireNonNull(techniqueId, "techniqueId");
        Objects.requireNonNull(middlewareId, "middlewareId");
        Objects.requireNonNull(specType, "specType");

        TechniqueRewriter<?> rewriter = rewriters.get(new Key(techniqueId, middlewareId));
        if (rewriter == null) {
            rewriter = rewriters.get(new Key(techniqueId, TechniqueRewriter.ANY_MIDDLEWARE));
        }
        if (rewriter == null) {
            return Optional.empty();
        }
        if (!rewriter.specType().isAssignableFrom(specType)) {
            throw new IllegalStateException(
                    "Rewriter for (" + techniqueId + ", " + middlewareId + ") expects "
                            + rewriter.specType().getName() + ", incompatible with " + specType.getName());
        }
        return Optional.of((TechniqueRewriter<S>) rewriter);
    }

    public <S extends AnonymizationSpec> TechniqueRewriter<S> require(
            String techniqueId, String middlewareId, Class<S> specType) {
        return find(techniqueId, middlewareId, specType)
                .orElseThrow(() -> new IllegalStateException(
                        "No TechniqueRewriter registered for technique='" + techniqueId
                                + "', middleware='" + middlewareId + "'"));
    }
}
