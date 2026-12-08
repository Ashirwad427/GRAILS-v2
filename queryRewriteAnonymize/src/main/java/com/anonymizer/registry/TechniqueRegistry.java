package com.anonymizer.registry;

import com.anonymizer.spi.AnonymizationSpec;
import com.anonymizer.spi.AnonymizationTechnique;
import com.anonymizer.spi.TechniqueEvaluation;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry mapping technique identifiers to {@link AnonymizationTechnique}
 * implementations.
 */
public final class TechniqueRegistry {

    private final Map<String, AnonymizationTechnique<?, ?>> techniques = new ConcurrentHashMap<>();

    public TechniqueRegistry register(AnonymizationTechnique<?, ?> technique) {
        Objects.requireNonNull(technique, "technique");
        techniques.put(technique.id(), technique);
        return this;
    }

    public Optional<AnonymizationTechnique<?, ?>> find(String techniqueId) {
        Objects.requireNonNull(techniqueId, "techniqueId");
        return Optional.ofNullable(techniques.get(techniqueId));
    }

    @SuppressWarnings("unchecked")
    public <S extends AnonymizationSpec, E extends TechniqueEvaluation>
    AnonymizationTechnique<S, E> requireForSpec(S spec) {
        Objects.requireNonNull(spec, "spec");
        AnonymizationTechnique<?, ?> technique = techniques.get(spec.techniqueId());
        if (technique == null) {
            throw new IllegalArgumentException(
                    "No AnonymizationTechnique registered for techniqueId='" + spec.techniqueId()
                            + "'. Registered techniques: " + techniques.keySet());
        }
        if (!technique.specType().isInstance(spec)) {
            throw new IllegalArgumentException(
                    "Technique '" + spec.techniqueId() + "' expects spec type "
                            + technique.specType().getName() + ", got " + spec.getClass().getName());
        }
        return (AnonymizationTechnique<S, E>) technique;
    }

    public Set<String> registeredIds() {
        return Set.copyOf(techniques.keySet());
    }
}
