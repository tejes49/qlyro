package io.github.tejes49.qlyro.core.advisor;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What the {@link Advisor} found for one coordinate.
 *
 * @param coordinate {@code Type.field}, the field whose {@code @listSize} sets the size
 * @param source where the estimate takes the size from today
 * @param samples number of list lengths observed where the estimate used {@code assumedSize} or the
 *     default list size
 * @param p50 median of those lengths, as a {@link Log2Histogram} bucket upper bound
 * @param p95 95th percentile, as a bucket upper bound
 * @param p99 99th percentile, as a bucket upper bound
 * @param max the longest list observed
 * @param currentSize the size the estimate assumes today ({@code assumedSize}, else the default list
 *     size)
 * @param suggestedSize {@code niceRound(p95 × headroom)}, or {@code null} while fewer than the minimum
 *     number of samples were observed
 * @param flags {@link Flag#OVER_ESTIMATING} and/or {@link Flag#UNDER_ESTIMATING}; empty without a
 *     suggestion
 * @param slicing requested-versus-returned totals for observations sized by a slicing argument, or
 *     {@code null} if there were none (informational only)
 */
public record Suggestion(
        String coordinate,
        Source source,
        long samples,
        long p50,
        long p95,
        long p99,
        long max,
        long currentSize,
        @Nullable Long suggestedSize,
        Set<Flag> flags,
        @Nullable Slicing slicing) {

    /**
     * Copies the flags so the record is immutable.
     *
     * @param coordinate coordinate
     * @param source size source
     * @param samples samples
     * @param p50 median
     * @param p95 95th percentile
     * @param p99 99th percentile
     * @param max maximum
     * @param currentSize current size
     * @param suggestedSize suggested size, or {@code null}
     * @param flags flags
     * @param slicing slicing totals, or {@code null}
     */
    public Suggestion {
        flags = Set.copyOf(flags);
    }

    /**
     * Tells whether a new {@code assumedSize} is suggested that differs from the current size.
     *
     * @return {@code true} when there is a suggestion and it changes the size
     */
    public boolean changesSize() {
        return suggestedSize != null && suggestedSize != currentSize;
    }

    /** Where the estimate takes a field's size from. */
    public enum Source {
        /** {@code @listSize(assumedSize: …)}. */
        ASSUMED_SIZE,
        /** No size information: {@code qlyro.default-list-size}. */
        DEFAULT_LIST_SIZE,
        /** {@code @listSize(slicingArguments: …)}; only the informational ratio applies. */
        SLICING_ARGUMENTS
    }

    /** What the observed sizes say about the current size. */
    public enum Flag {
        /** The suggested size is less than half of the current size. */
        OVER_ESTIMATING,
        /** The 95th percentile is above the current size. */
        UNDER_ESTIMATING
    }

    /**
     * Observations of a field sized by a slicing argument.
     *
     * @param samples number of lists observed
     * @param requested sum of the sizes requested
     * @param returned sum of the lengths returned
     */
    public record Slicing(long samples, long requested, long returned) {

        /**
         * Returns {@code returned / requested}: how much of what clients ask for they get.
         *
         * @return the ratio, or 0 when nothing was requested
         */
        public double returnedRatio() {
            return requested == 0 ? 0 : (double) returned / requested;
        }
    }
}
