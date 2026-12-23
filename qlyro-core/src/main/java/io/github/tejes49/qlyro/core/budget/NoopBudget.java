package io.github.tejes49.qlyro.core.budget;

import java.util.Optional;

/** The default budget: every operation is allowed, nothing is tracked, and there is no snapshot. */
public final class NoopBudget implements CostBudget {

    /** The single instance. */
    public static final NoopBudget INSTANCE = new NoopBudget();

    private static final BudgetDecision ALLOWED = BudgetDecision.uncharged(Long.MAX_VALUE);

    private NoopBudget() {}

    /**
     * Always lets the operation run without charging it.
     *
     * @param clientKey ignored
     * @param points ignored
     * @return an uncharged decision with {@code Long.MAX_VALUE} remaining
     */
    @Override
    public BudgetDecision tryConsume(String clientKey, long points) {
        return ALLOWED;
    }

    /**
     * Does nothing.
     *
     * @param clientKey ignored
     * @param points ignored
     */
    @Override
    public void refund(String clientKey, long points) {}

    /**
     * Returns no snapshot.
     *
     * @param clientKey ignored
     * @return empty
     */
    @Override
    public Optional<BudgetSnapshot> snapshot(String clientKey) {
        return Optional.empty();
    }
}
