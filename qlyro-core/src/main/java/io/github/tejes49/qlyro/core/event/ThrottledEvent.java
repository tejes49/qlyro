package io.github.tejes49.qlyro.core.event;

import io.github.tejes49.qlyro.core.budget.BudgetDecision;

/**
 * The client's budget could not pay an operation's requested cost (§7.6).
 *
 * @param operation the operation
 * @param requested the requested cost
 * @param decision the budget's answer: remaining points and when to retry
 * @param wouldThrottle {@code true} in measure mode, where the operation runs anyway and nothing is
 *     consumed; {@code false} when it was rejected with {@code QLYRO_THROTTLED}
 */
public record ThrottledEvent(OperationInfo operation, long requested, BudgetDecision decision, boolean wouldThrottle) {}
