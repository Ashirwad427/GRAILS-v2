package com.anonymizer.model;

import com.anonymizer.spi.AnonymizationSpec;
import com.anonymizer.spi.TechniqueEvaluation;

import java.util.List;
import java.util.Map;

/**
 * Encapsulates the outcome of an anonymisation execution, including the
 * technique and middleware identifiers, rewritten SQL, result rows, specs,
 * evaluations, and observability flags.
 *
 * @param <S> spec type
 * @param <E> evaluation type
 */
public final class AnonymizationExecutionResult<S extends AnonymizationSpec, E extends TechniqueEvaluation> {

    private final String techniqueId;
    private final String middlewareId;
    private final String rewrittenSql;
    private final List<Map<String, Object>> resultRows;
    private final S initialSpec;
    private final S finalSpec;
    private final E initialEvaluation;
    private final E finalEvaluation;
    private final int stepsExecuted;
    private final boolean agentInvoked;
    private final boolean budgetExceeded;
    private final boolean cappedAtMaxSteps;
    private final boolean cacheHit;
    private final long totalDurationMs;

    private AnonymizationExecutionResult(Builder<S, E> b) {
        this.techniqueId = b.techniqueId;
        this.middlewareId = b.middlewareId;
        this.rewrittenSql = b.rewrittenSql;
        this.resultRows = b.resultRows == null ? List.of() : List.copyOf(b.resultRows);
        this.initialSpec = b.initialSpec;
        this.finalSpec = b.finalSpec;
        this.initialEvaluation = b.initialEvaluation;
        this.finalEvaluation = b.finalEvaluation;
        this.stepsExecuted = b.stepsExecuted;
        this.agentInvoked = b.agentInvoked;
        this.budgetExceeded = b.budgetExceeded;
        this.cappedAtMaxSteps = b.cappedAtMaxSteps;
        this.cacheHit = b.cacheHit;
        this.totalDurationMs = b.totalDurationMs;
    }

    public String techniqueId() { return techniqueId; }
    public String middlewareId() { return middlewareId; }
    public String rewrittenSql() { return rewrittenSql; }
    public List<Map<String, Object>> resultRows() { return resultRows; }
    public S initialSpec() { return initialSpec; }
    public S finalSpec() { return finalSpec; }
    public E initialEvaluation() { return initialEvaluation; }
    public E finalEvaluation() { return finalEvaluation; }
    public int stepsExecuted() { return stepsExecuted; }
    public boolean agentInvoked() { return agentInvoked; }
    public boolean budgetExceeded() { return budgetExceeded; }
    public boolean cappedAtMaxSteps() { return cappedAtMaxSteps; }
    public boolean cacheHit() { return cacheHit; }
    public long totalDurationMs() { return totalDurationMs; }

    public double initialLossScore() {
        return initialEvaluation != null ? initialEvaluation.lossScore() : 0.0;
    }

    public double finalLossScore() {
        return finalEvaluation != null ? finalEvaluation.lossScore() : 0.0;
    }

    public boolean satisfied() {
        return finalEvaluation != null && finalEvaluation.isSatisfied();
    }

    public <T extends TechniqueEvaluation> T initialEvaluationAs(Class<T> type) {
        return type.cast(initialEvaluation);
    }

    public <T extends TechniqueEvaluation> T finalEvaluationAs(Class<T> type) {
        return type.cast(finalEvaluation);
    }

    @Override
    public String toString() {
        return "AnonymizationExecutionResult{technique=" + techniqueId
                + ", middleware=" + middlewareId
                + ", steps=" + stepsExecuted
                + ", agentInvoked=" + agentInvoked
                + ", initialLoss=" + String.format("%.4f", initialLossScore())
                + ", finalLoss=" + String.format("%.4f", finalLossScore())
                + ", satisfied=" + satisfied()
                + ", capped=" + cappedAtMaxSteps
                + ", budgetExceeded=" + budgetExceeded
                + ", cacheHit=" + cacheHit
                + ", durationMs=" + totalDurationMs + "}";
    }

    public static <S extends AnonymizationSpec, E extends TechniqueEvaluation> Builder<S, E> builder() {
        return new Builder<>();
    }

    public static final class Builder<S extends AnonymizationSpec, E extends TechniqueEvaluation> {
        private String techniqueId;
        private String middlewareId;
        private String rewrittenSql;
        private List<Map<String, Object>> resultRows;
        private S initialSpec;
        private S finalSpec;
        private E initialEvaluation;
        private E finalEvaluation;
        private int stepsExecuted;
        private boolean agentInvoked;
        private boolean budgetExceeded;
        private boolean cappedAtMaxSteps;
        private boolean cacheHit;
        private long totalDurationMs;

        public Builder<S, E> techniqueId(String v) { this.techniqueId = v; return this; }
        public Builder<S, E> middlewareId(String v) { this.middlewareId = v; return this; }
        public Builder<S, E> rewrittenSql(String v) { this.rewrittenSql = v; return this; }
        public Builder<S, E> resultRows(List<Map<String, Object>> v) { this.resultRows = v; return this; }
        public Builder<S, E> initialSpec(S v) { this.initialSpec = v; return this; }
        public Builder<S, E> finalSpec(S v) { this.finalSpec = v; return this; }
        public Builder<S, E> initialEvaluation(E v) { this.initialEvaluation = v; return this; }
        public Builder<S, E> finalEvaluation(E v) { this.finalEvaluation = v; return this; }
        public Builder<S, E> stepsExecuted(int v) { this.stepsExecuted = v; return this; }
        public Builder<S, E> agentInvoked(boolean v) { this.agentInvoked = v; return this; }
        public Builder<S, E> budgetExceeded(boolean v) { this.budgetExceeded = v; return this; }
        public Builder<S, E> cappedAtMaxSteps(boolean v) { this.cappedAtMaxSteps = v; return this; }
        public Builder<S, E> cacheHit(boolean v) { this.cacheHit = v; return this; }
        public Builder<S, E> totalDurationMs(long v) { this.totalDurationMs = v; return this; }

        public AnonymizationExecutionResult<S, E> build() {
            return new AnonymizationExecutionResult<>(this);
        }
    }
}
