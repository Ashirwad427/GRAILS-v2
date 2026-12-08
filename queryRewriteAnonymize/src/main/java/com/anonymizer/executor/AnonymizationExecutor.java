package com.anonymizer.executor;

import com.anonymizer.model.AnonymizationExecutionResult;
import com.anonymizer.model.QueryAnalysis;
import com.anonymizer.model.RewrittenQuery;
import com.anonymizer.registry.RewriterRegistry;
import com.anonymizer.registry.TechniqueRegistry;
import com.anonymizer.spi.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Middleware-agnostic, technique-agnostic bounded reactive anonymisation
 * execution agent.
 *
 * <p>Coordinates query analysis, prerequisite spec validation, spec caching,
 * middleware-specific query rewriting, evaluation, and optional bounded
 * reactive refinement for any registered {@link AnonymizationTechnique} and
 * {@link QueryMiddleware}.</p>
 */
public class AnonymizationExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(AnonymizationExecutor.class);

    private final QueryMiddleware middleware;
    private final TechniqueRegistry techniqueRegistry;
    private final RewriterRegistry rewriterRegistry;
    private final SchemaCatalog schemaCatalog;
    private final SpecCache specCache;
    private final int maxRefinementSteps;
    private final long maxLoopDurationMs;
    private final boolean enableShapeCache;

    private AnonymizationExecutor(Builder b) {
        this.middleware = Objects.requireNonNull(b.middleware, "middleware");
        this.techniqueRegistry = Objects.requireNonNull(b.techniqueRegistry, "techniqueRegistry");
        this.rewriterRegistry = Objects.requireNonNull(b.rewriterRegistry, "rewriterRegistry");
        this.schemaCatalog = b.schemaCatalog != null
                ? b.schemaCatalog
                : b.middleware.schemaCatalog().orElse(null);
        this.specCache = b.specCache;
        this.maxRefinementSteps = b.maxRefinementSteps > 0 ? b.maxRefinementSteps : 2;
        this.maxLoopDurationMs = b.maxLoopDurationMs > 0 ? b.maxLoopDurationMs : 10_000L;
        this.enableShapeCache = b.enableShapeCache;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Executes the anonymisation pipeline for {@code originalSql} using the
     * technique identified by {@code baselineSpec.techniqueId()}.
     *
     * @param originalSql  the original SQL query
     * @param baselineSpec the baseline technique-specific specification
     * @param <S>          spec type
     * @param <E>          evaluation type
     * @return execution outcome including rewritten SQL, result rows, and metrics
     */
    public <S extends AnonymizationSpec, E extends TechniqueEvaluation>
    AnonymizationExecutionResult<S, E> execute(String originalSql, S baselineSpec) {
        long startTime = System.currentTimeMillis();
        Objects.requireNonNull(originalSql, "originalSql");
        Objects.requireNonNull(baselineSpec, "baselineSpec");

        AnonymizationTechnique<S, E> technique = techniqueRegistry.requireForSpec(baselineSpec);
        TechniqueRewriter<S> rewriter = rewriterRegistry.require(
                technique.id(), middleware.id(), technique.specType());

        QueryAnalysis analysis = middleware.analyze(originalSql);
        String queryShapeHash = analysis.queryShapeHash();
        String schemaVersion = schemaCatalog != null ? schemaCatalog.getSchemaVersion() : "default";
        String policyCacheKey = baselineSpec.policyCacheKey();

        List<String> baselineErrors = technique.validateSpec(baselineSpec, analysis, schemaCatalog);
        if (!baselineErrors.isEmpty()) {
            throw new IllegalArgumentException(
                    "Invalid baseline spec for technique '" + technique.id() + "': "
                            + String.join("; ", baselineErrors));
        }

        boolean cacheHit = false;
        S currentSpec = baselineSpec;
        if (enableShapeCache && specCache != null) {
            Optional<AnonymizationSpec> cached = specCache.get(
                    technique.id(), queryShapeHash, policyCacheKey, schemaVersion);
            if (cached.isPresent() && technique.specType().isInstance(cached.get())) {
                S cachedSpec = technique.specType().cast(cached.get());
                List<String> cacheErrors = technique.validateSpec(cachedSpec, analysis, schemaCatalog);
                if (cacheErrors.isEmpty()) {
                    currentSpec = cachedSpec;
                    cacheHit = true;
                    LOG.info("Cache hit for technique={}, queryShape={}, policy={}",
                            technique.id(), queryShapeHash, policyCacheKey);
                }
            }
        }

        RewrittenQuery rewrittenQuery = rewriter.rewrite(originalSql, currentSpec, middleware);
        E initialEvaluation = technique.evaluate(originalSql, rewrittenQuery, currentSpec, middleware);
        E currentEvaluation = initialEvaluation;

        LOG.info("Baseline execution [technique={}, middleware={}]: satisfied={}, lossScore={}",
                technique.id(), middleware.id(), currentEvaluation.isSatisfied(), currentEvaluation.lossScore());

        if (currentEvaluation.isEmptyResult()) {
            LOG.info("Empty result set, returning immediately without refinement");
            return AnonymizationExecutionResult.<S, E>builder()
                    .techniqueId(technique.id())
                    .middlewareId(middleware.id())
                    .rewrittenSql(rewrittenQuery.anonymizedSql())
                    .resultRows(currentEvaluation.resultRows())
                    .initialSpec(baselineSpec)
                    .finalSpec(currentSpec)
                    .initialEvaluation(initialEvaluation)
                    .finalEvaluation(currentEvaluation)
                    .stepsExecuted(0)
                    .agentInvoked(false)
                    .budgetExceeded(false)
                    .cappedAtMaxSteps(false)
                    .cacheHit(cacheHit)
                    .totalDurationMs(System.currentTimeMillis() - startTime)
                    .build();
        }

        if (currentEvaluation.isSatisfied() || !technique.supportsRefinement()) {
            cacheWinningSpec(technique.id(), queryShapeHash, policyCacheKey, schemaVersion, currentSpec);
            return AnonymizationExecutionResult.<S, E>builder()
                    .techniqueId(technique.id())
                    .middlewareId(middleware.id())
                    .rewrittenSql(rewrittenQuery.anonymizedSql())
                    .resultRows(currentEvaluation.resultRows())
                    .initialSpec(baselineSpec)
                    .finalSpec(currentSpec)
                    .initialEvaluation(initialEvaluation)
                    .finalEvaluation(currentEvaluation)
                    .stepsExecuted(0)
                    .agentInvoked(false)
                    .budgetExceeded(false)
                    .cappedAtMaxSteps(false)
                    .cacheHit(cacheHit)
                    .totalDurationMs(System.currentTimeMillis() - startTime)
                    .build();
        }

        LOG.info("Initial evaluation did not satisfy policy (lossScore={}), entering refinement loop",
                currentEvaluation.lossScore());

        boolean agentInvoked = false;
        int stepsExecuted = 0;
        boolean cappedAtMaxSteps = false;
        boolean budgetExceeded = false;

        S bestSpec = currentSpec;
        E bestEvaluation = currentEvaluation;
        RewrittenQuery bestRewritten = rewrittenQuery;

        List<S> stepHistory = new ArrayList<>();
        stepHistory.add(currentSpec);

        while (stepsExecuted < maxRefinementSteps) {
            long elapsed = System.currentTimeMillis() - startTime;
            if (elapsed >= maxLoopDurationMs) {
                budgetExceeded = true;
                LOG.warn("Wall-clock budget exhausted after {}ms (limit={}ms)", elapsed, maxLoopDurationMs);
                break;
            }

            agentInvoked = true;
            long agentStart = System.currentTimeMillis();
            Optional<S> proposedOpt;
            try {
                RefinementContext<S, E> context = new RefinementContext<>(
                        currentSpec, currentEvaluation, stepHistory, analysis);
                proposedOpt = technique.proposeRefinement(context);
            } catch (Exception e) {
                LOG.error("RefinementAgent threw exception at step {}: {}", stepsExecuted + 1, e.getMessage());
                break;
            }
            LOG.info("RefinementAgent responded in {}ms", System.currentTimeMillis() - agentStart);

            if (proposedOpt.isEmpty()) {
                LOG.info("RefinementAgent returned empty (no further refinement possible)");
                break;
            }

            S proposed = proposedOpt.get();

            if (proposed.equals(currentSpec)) {
                LOG.info("Proposed spec is identical to current (no-op), stopping");
                break;
            }

            List<String> validationErrors = technique.validateRefinement(
                    currentSpec, proposed, analysis, schemaCatalog);
            if (!validationErrors.isEmpty()) {
                LOG.warn("Proposed spec rejected due to validation errors: {}", validationErrors);
                break;
            }

            RewrittenQuery candidateRewritten;
            try {
                candidateRewritten = rewriter.rewrite(originalSql, proposed, middleware);
            } catch (IllegalArgumentException e) {
                LOG.warn("Proposed spec failed query rewrite: {}", e.getMessage());
                break;
            }

            stepsExecuted++;
            currentSpec = proposed;
            stepHistory.add(currentSpec);
            rewrittenQuery = candidateRewritten;

            long evalStart = System.currentTimeMillis();
            currentEvaluation = technique.evaluate(originalSql, rewrittenQuery, currentSpec, middleware);
            LOG.info("Step {}: satisfied={}, lossScore={}, evalLatency={}ms",
                    stepsExecuted, currentEvaluation.isSatisfied(),
                    currentEvaluation.lossScore(), System.currentTimeMillis() - evalStart);

            if (technique.isBetterOrEqual(currentEvaluation, bestEvaluation)) {
                bestSpec = currentSpec;
                bestEvaluation = currentEvaluation;
                bestRewritten = rewrittenQuery;
            }

            if (currentEvaluation.isSatisfied()) {
                LOG.info("Policy satisfied after {} refinement step(s)", stepsExecuted);
                break;
            }
        }

        if (stepsExecuted >= maxRefinementSteps && !bestEvaluation.isSatisfied()) {
            cappedAtMaxSteps = true;
            LOG.warn("Capped at maxRefinementSteps={} with lossScore={}",
                    maxRefinementSteps, bestEvaluation.lossScore());
        }

        cacheWinningSpec(technique.id(), queryShapeHash, policyCacheKey, schemaVersion, bestSpec);

        return AnonymizationExecutionResult.<S, E>builder()
                .techniqueId(technique.id())
                .middlewareId(middleware.id())
                .rewrittenSql(bestRewritten.anonymizedSql())
                .resultRows(bestEvaluation.resultRows())
                .initialSpec(baselineSpec)
                .finalSpec(bestSpec)
                .initialEvaluation(initialEvaluation)
                .finalEvaluation(bestEvaluation)
                .stepsExecuted(stepsExecuted)
                .agentInvoked(agentInvoked)
                .budgetExceeded(budgetExceeded)
                .cappedAtMaxSteps(cappedAtMaxSteps)
                .cacheHit(cacheHit)
                .totalDurationMs(System.currentTimeMillis() - startTime)
                .build();
    }

    private void cacheWinningSpec(
            String techniqueId,
            String queryShapeHash,
            String policyCacheKey,
            String schemaVersion,
            AnonymizationSpec spec) {
        if (enableShapeCache && specCache != null) {
            specCache.put(techniqueId, queryShapeHash, policyCacheKey, schemaVersion, spec);
            LOG.info("Cached winning spec for technique={}, queryShape={}, policy={}",
                    techniqueId, queryShapeHash, policyCacheKey);
        }
    }

    public static final class Builder {
        private QueryMiddleware middleware;
        private TechniqueRegistry techniqueRegistry = new TechniqueRegistry();
        private RewriterRegistry rewriterRegistry = new RewriterRegistry();
        private SchemaCatalog schemaCatalog;
        private SpecCache specCache;
        private int maxRefinementSteps = 2;
        private long maxLoopDurationMs = 10_000L;
        private boolean enableShapeCache = true;

        public Builder middleware(QueryMiddleware middleware) {
            this.middleware = middleware;
            return this;
        }

        public Builder techniqueRegistry(TechniqueRegistry techniqueRegistry) {
            this.techniqueRegistry = Objects.requireNonNull(techniqueRegistry, "techniqueRegistry");
            return this;
        }

        public Builder rewriterRegistry(RewriterRegistry rewriterRegistry) {
            this.rewriterRegistry = Objects.requireNonNull(rewriterRegistry, "rewriterRegistry");
            return this;
        }

        public Builder registerTechnique(AnonymizationTechnique<?, ?> technique) {
            this.techniqueRegistry.register(technique);
            return this;
        }

        public Builder registerRewriter(TechniqueRewriter<?> rewriter) {
            this.rewriterRegistry.register(rewriter);
            return this;
        }

        public Builder schemaCatalog(SchemaCatalog schemaCatalog) {
            this.schemaCatalog = schemaCatalog;
            return this;
        }

        public Builder specCache(SpecCache specCache) {
            this.specCache = specCache;
            return this;
        }

        public Builder maxRefinementSteps(int maxRefinementSteps) {
            this.maxRefinementSteps = maxRefinementSteps;
            return this;
        }

        public Builder maxLoopDurationMs(long maxLoopDurationMs) {
            this.maxLoopDurationMs = maxLoopDurationMs;
            return this;
        }

        public Builder enableShapeCache(boolean enableShapeCache) {
            this.enableShapeCache = enableShapeCache;
            return this;
        }

        public AnonymizationExecutor build() {
            return new AnonymizationExecutor(this);
        }
    }
}
