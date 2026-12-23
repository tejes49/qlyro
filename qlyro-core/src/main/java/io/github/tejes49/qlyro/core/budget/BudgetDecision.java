package io.github.tejes49.qlyro.core.budget;

/**
 * The answer of {@link CostBudget#tryConsume}.
 *
 * <p>{@code consumed} says whether the operation may run; {@code charged} says whether points were
 * really taken from the bucket. An operation that was allowed without taking points (a store that is
 * unavailable and serves operations uncharged, a zero-point request) is {@linkplain #uncharged
 * uncharged}: it is never refunded, so a refund can only return points that were taken.
 *
 * @param consumed whether the operation may run (the points were consumed, or it was let through)
 * @param remaining points left in the bucket after the call
 * @param retryAfterSeconds when the points were not consumed, seconds until the bucket could pay them
 *     (at least 1); 0 when consumed
 * @param charged whether points were actually taken from the bucket; only when consumed
 */
public record BudgetDecision(boolean consumed, long remaining, long retryAfterSeconds, boolean charged) {

    /**
     * Validates the decision.
     *
     * @param consumed whether the operation may run
     * @param remaining points left, at least 0
     * @param retryAfterSeconds 0 when consumed, otherwise at least 1
     * @param charged whether points were taken; requires {@code consumed}
     */
    public BudgetDecision {
        if (charged && !consumed) {
            throw new IllegalArgumentException("a decision that did not consume cannot be charged");
        }
        if (remaining < 0) {
            throw new IllegalArgumentException("remaining must be at least 0, got " + remaining);
        }
        if (consumed ? retryAfterSeconds != 0 : retryAfterSeconds < 1) {
            throw new IllegalArgumentException(
                    "retryAfterSeconds must be 0 when consumed and at least 1 otherwise, got " + retryAfterSeconds);
        }
    }

    /**
     * A decision whose points, when consumed, were taken from the bucket ({@code charged == consumed}).
     *
     * @param consumed whether the points were consumed
     * @param remaining points left, at least 0
     * @param retryAfterSeconds 0 when consumed, otherwise at least 1
     */
    public BudgetDecision(boolean consumed, long remaining, long retryAfterSeconds) {
        this(consumed, remaining, retryAfterSeconds, consumed);
    }

    /**
     * The operation may run, but no points were taken from the bucket, so it is never refunded.
     *
     * @param remaining points in the bucket (0 when unknown)
     * @return the decision
     */
    public static BudgetDecision uncharged(long remaining) {
        return new BudgetDecision(true, remaining, 0, false);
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
