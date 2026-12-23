package io.github.tejes49.qlyro.spring.budget;

import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import java.util.Objects;

/**
 * SPI: chooses the bucket size and refill speed for a client (CLAUDE.md §5.4). The default gives every
 * client {@code qlyro.budget.capacity} and {@code qlyro.budget.restore-rate}; define a bean to give
 * clients different budgets, for example by plan.
 *
 * <p>A policy is applied when a client's bucket is created. A bucket that already exists keeps its
 * policy until it is dropped: locally after {@code qlyro.budget.local.idle-timeout} or on eviction, in
 * Redis when its key expires.
 */
@FunctionalInterface
public interface BudgetPolicyResolver {

    /**
     * Returns the policy for a client.
     *
     * @param clientKey the client's bucket key (the anonymous key when none was found)
     * @return the policy, never {@code null}
     */
    BudgetPolicy resolve(String clientKey);

    /**
     * Returns a resolver that gives every client the same policy.
     *
     * @param policy the policy
     * @return the resolver
     */
    static BudgetPolicyResolver global(BudgetPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        return clientKey -> policy;
    }
}
