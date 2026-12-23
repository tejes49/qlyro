package io.github.tejes49.qlyro.core.budget;

import java.util.Optional;

/**
 * SPI: a per-client points budget (CLAUDE.md §5.4, §7.6). Implementations must be thread-safe.
 *
 * <p>Before execution QLYRO calls {@link #tryConsume} with the operation's requested cost; after
 * execution it calls {@link #refund} with the difference between requested and actual cost. A call to
 * {@code tryConsume} that cannot be paid in full must consume nothing. {@code refund} is called only
 * for an operation whose decision was {@linkplain BudgetDecision#charged() charged}: a budget that lets
 * an operation through without taking points answers {@link BudgetDecision#uncharged} and is never
 * asked to refund it.
 */
public interface CostBudget {

    /**
     * Consumes {@code points} from the client's bucket if, and only if, it can pay them all.
     *
     * @param clientKey the client's bucket key
     * @param points points to consume, at least 0
     * @return whether the points were consumed, what remains, and when to retry if they were not
     */
    BudgetDecision tryConsume(String clientKey, long points);

    /**
     * Returns points to the client's bucket, never above its capacity.
     *
     * @param clientKey the client's bucket key
     * @param points points to return, at least 1
     */
    void refund(String clientKey, long points);

    /**
     * Returns the current state of the client's bucket, for {@code extensions.cost} and the RateLimit
     * headers.
     *
     * @param clientKey the client's bucket key
     * @return the bucket's state, or empty if this budget keeps none
     */
    Optional<BudgetSnapshot> snapshot(String clientKey);
}
