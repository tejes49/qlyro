package io.github.tejes49.qlyro.core;

/**
 * Which formula turns weights and list sizes into a cost.
 *
 * <p>Both models share weights, sizes and argument costs; they differ only in where the list size
 * multiplies. For {@code users(max: 5) { age }} with {@code age @cost(weight: 2)}: federation scores
 * {@code 5 × (1 + 2) = 15}, IBM scores {@code 1 + 5 × 2 = 11}.
 */
public enum CostModelKind {
    /**
     * Apollo Federation demand-control model: the list size multiplies the item weight and everything
     * selected below it, so every returned object is charged. The default.
     */
    FEDERATION,

    /**
     * IBM GraphQL Cost Directive model: the list resolver's own weight is charged once and the list
     * size multiplies only the selections below it.
     */
    IBM
}
