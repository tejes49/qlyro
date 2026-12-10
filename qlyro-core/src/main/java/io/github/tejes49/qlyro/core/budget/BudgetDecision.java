package io.github.tejes49.qlyro.core.budget;

/**
 * The answer of {@link CostBudget#tryConsume}.
 *
 * @param consumed whether the points were consumed
 * @param remaining points left in the bucket after the call
 * @param retryAfterSeconds when the points were not consumed, seconds until the bucket could pay them
 *     (at least 1); 0 when consumed
 */
public record BudgetDecision(boolean consumed, long remaining, long retryAfterSeconds) {

    /**
     * Validates the decision.
     *
     * @param consumed whether the points were consumed
     * @param remaining points left, at least 0
     * @param retryAfterSeconds 0 when consumed, otherwise at least 1
     */
    public BudgetDecision {
        if (remaining < 0) {
            throw new IllegalArgumentException("remaining must be at least 0, got " + remaining);
        }
        if (consumed ? retryAfterSeconds != 0 : retryAfterSeconds < 1) {
            throw new IllegalArgumentException(
                    "retryAfterSeconds must be 0 when consumed and at least 1 otherwise, got " + retryAfterSeconds);
        }
    }

    /**
     * The points were consumed.
     *
     * @param remaining points left after consuming
     * @return the decision
     */
    public static BudgetDecision consumed(long remaining) {
        return new BudgetDecision(true, remaining, 0);
    }

    /**
     * The bucket could not pay; nothing was consumed.
     *
     * @param remaining points in the bucket
     * @param retryAfterSeconds seconds until it could pay, at least 1
     * @return the decision
     */
    public static BudgetDecision rejected(long remaining, long retryAfterSeconds) {
        return new BudgetDecision(false, remaining, retryAfterSeconds);
    }
}
