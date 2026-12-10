/**
 * Points budgets (CLAUDE.md §7.6): the {@link io.github.tejes49.qlyro.core.budget.CostBudget} SPI that
 * charges each operation's requested cost to a per-client bucket and refunds the difference after
 * execution. {@link io.github.tejes49.qlyro.core.budget.NoopBudget} is the default; the Spring Boot
 * starter provides Bucket4j-backed budgets.
 */
@NullMarked
package io.github.tejes49.qlyro.core.budget;

import org.jspecify.annotations.NullMarked;
