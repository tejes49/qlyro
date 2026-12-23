package io.github.tejes49.qlyro.core.calc;

/**
 * Receives the list lengths found in the response while {@link CostCalculator#actual(
 * graphql.normalized.ExecutableNormalizedOperation, io.github.tejes49.qlyro.core.schema.CostModel,
 * io.github.tejes49.qlyro.core.QlyroConfig, Object, boolean, ListSizeObserver) actual cost} is computed,
 * for calibration (CLAUDE.md §9 Phase 6). Called once per list in the response, under the coordinate
 * whose {@code @listSize} sets its size; implementations must be cheap and thread-safe.
 */
public interface ListSizeObserver {

    /**
     * A list whose estimate used {@code assumedSize} or the default list size.
     *
     * @param coordinate {@code Type.field} carrying (or lacking) the {@code @listSize}
     * @param length the returned length
     */
    void recordAssumed(String coordinate, long length);

    /**
     * A list whose estimate used a slicing argument.
     *
     * @param coordinate {@code Type.field} carrying the {@code @listSize}
     * @param requested the size the slicing argument asked for
     * @param length the returned length
     */
    void recordSliced(String coordinate, long requested, long length);
}
