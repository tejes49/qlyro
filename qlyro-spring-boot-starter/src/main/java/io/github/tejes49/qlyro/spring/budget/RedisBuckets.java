package io.github.tejes49.qlyro.spring.budget;

import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;

/**
 * The Redis calls of {@link Bucket4jRedisBudget}, behind its circuit breaker. Every method may throw a
 * {@link RuntimeException} when Redis cannot be reached or does not answer in time.
 */
interface RedisBuckets extends AutoCloseable {

    /** Consumes from the client's bucket, creating it with {@code policy} when absent. */
    BudgetDecision consume(String clientKey, BudgetPolicy policy, long points);

    /** Adds points back to the client's bucket (capped at its capacity). */
    void refund(String clientKey, BudgetPolicy policy, long points);

    /** Points available in the client's bucket, creating it with {@code policy} when absent. */
    long available(String clientKey, BudgetPolicy policy);

    /** Starts connecting in the background, without waiting; a later call reuses the attempt. */
    default void connectInBackground() {}

    /** Releases what this object opened. */
    @Override
    void close();
}
