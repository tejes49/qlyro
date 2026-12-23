/**
 * Calibration advisor (CLAUDE.md §9 Phase 6): observed list sizes from real responses, and the
 * {@code @listSize(assumedSize: …)} values they suggest.
 *
 * <p>{@link io.github.tejes49.qlyro.core.advisor.ListSizeRecorder} collects, per schema coordinate,
 * the list lengths found while computing the actual cost of executed operations;
 * {@link io.github.tejes49.qlyro.core.advisor.Advisor} turns them into
 * {@link io.github.tejes49.qlyro.core.advisor.Suggestion}s. Data is in memory, per instance.
 */
@NullMarked
package io.github.tejes49.qlyro.core.advisor;

import org.jspecify.annotations.NullMarked;
