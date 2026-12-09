package io.github.tejes49.qlyro.core.calc;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Result of {@link CostCalculator}: an estimated or actual operation cost (CLAUDE.md §6.9).
 *
 * @param total the cost in points, computed in {@code double}; may be NaN or infinite on overflow
 * @param slicingViolations {@code requireOneSlicingArgument} violations found while estimating
 *     (always empty for actual costs)
 * @param breakdown per-coordinate detail, or {@code null} if not requested
 */
public record CostResult(
        double total,
        List<SlicingViolation> slicingViolations,
        @Nullable CostBreakdown breakdown) {

    /**
     * Copies the violation list so the record is immutable.
     *
     * @param total the cost
     * @param slicingViolations violations
     * @param breakdown detail, or {@code null}
     */
    public CostResult {
        slicingViolations = List.copyOf(slicingViolations);
    }

    /**
     * Returns the cost rounded to whole points: {@code requested = ceil(estimated)} or
     * {@code actualPoints = ceil(actual)} (§6.9).
     *
     * @return points, never negative; {@link Long#MAX_VALUE} if the total is NaN, infinite or too large
     */
    public long points() {
        return toPoints(total);
    }

    /**
     * Rounds a cost to whole points per §6.9.
     *
     * @param cost a cost in points
     * @return {@code ceil(cost)}, at least 0; {@link Long#MAX_VALUE} for NaN, infinity or overflow
     */
    public static long toPoints(double cost) {
        if (Double.isNaN(cost) || Double.isInfinite(cost)) {
            return Long.MAX_VALUE;
        }
        double ceiling = Math.ceil(cost);
        if (ceiling <= 0) {
            return 0;
        }
        return ceiling >= 0x1p63 ? Long.MAX_VALUE : (long) ceiling;
    }
}
