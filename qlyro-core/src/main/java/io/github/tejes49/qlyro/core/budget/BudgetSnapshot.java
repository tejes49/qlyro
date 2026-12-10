package io.github.tejes49.qlyro.core.budget;

/**
 * The state of one client's bucket (the {@code budget} block of {@code extensions.cost}, §7.4).
 *
 * @param capacity most points the bucket holds
 * @param remaining points available now
 * @param restoreRate points restored per second
 */
public record BudgetSnapshot(long capacity, long remaining, long restoreRate) {

    /**
     * Validates the snapshot.
     *
     * @param capacity capacity, at least 0
     * @param remaining remaining points, at least 0
     * @param restoreRate restore rate, at least 0
     */
    public BudgetSnapshot {
        if (capacity < 0 || remaining < 0 || restoreRate < 0) {
            throw new IllegalArgumentException("budget values must be at least 0, got capacity " + capacity
                    + ", remaining " + remaining + ", restoreRate " + restoreRate);
        }
    }
}
