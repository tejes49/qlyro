package io.github.tejes49.qlyro.core.budget;

/**
 * The size and refill speed of a client's bucket (§7.6): {@code qlyro.budget.capacity} and
 * {@code qlyro.budget.restore-rate} by default, or per client through the starter's
 * {@code BudgetPolicyResolver}.
 *
 * @param capacity most points the bucket holds
 * @param restoreRate points restored per second
 */
public record BudgetPolicy(long capacity, long restoreRate) {

    /**
     * Validates the policy.
     *
     * @param capacity capacity, at least 1
     * @param restoreRate restore rate, at least 1
     */
    public BudgetPolicy {
        if (capacity < 1 || restoreRate < 1) {
            throw new IllegalArgumentException(
                    "capacity and restoreRate must be at least 1, got " + capacity + " and " + restoreRate);
        }
    }
}
