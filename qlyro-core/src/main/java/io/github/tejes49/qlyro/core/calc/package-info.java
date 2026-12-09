/**
 * Cost calculation (CLAUDE.md §6.4–§6.9): one walk over graphql-java's
 * {@code ExecutableNormalizedOperation} that prices an operation before execution (estimated cost)
 * or from its response (actual cost), in the federation or IBM model.
 *
 * <p>Entry points: {@link io.github.tejes49.qlyro.core.calc.NormalizedOperations} to build the
 * normalized operation with QLYRO's analysis limits, and
 * {@link io.github.tejes49.qlyro.core.calc.CostCalculator} to price it.
 */
@NullMarked
package io.github.tejes49.qlyro.core.calc;

import org.jspecify.annotations.NullMarked;
