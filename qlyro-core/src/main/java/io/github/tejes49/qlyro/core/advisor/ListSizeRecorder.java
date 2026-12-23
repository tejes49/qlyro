package io.github.tejes49.qlyro.core.advisor;

import io.github.tejes49.qlyro.core.calc.CostBreakdown;
import io.github.tejes49.qlyro.core.calc.ListSizeObserver;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Observed list sizes per schema coordinate ({@code Type.field}), collected while the actual cost of
 * executed operations is computed (CLAUDE.md §9 Phase 6). Thread-safe and lock-free on the recording
 * path.
 *
 * <p>Two kinds of observation are kept per coordinate:
 *
 * <ul>
 *   <li><b>assumed</b> — the estimate used {@code assumedSize} or the default list size; the returned
 *       length goes into a {@link Log2Histogram}, from which {@link Advisor} suggests a new
 *       {@code assumedSize};
 *   <li><b>sliced</b> — the estimate used a slicing argument; requested and returned totals are kept
 *       for an informational ratio only.
 * </ul>
 *
 * <p>For a field with {@code @listSize(sizedFields: …)} the observation is the length of the sized
 * child list, kept under the field's own coordinate (where the directive is). The recorder also sums,
 * per coordinate, the inclusive estimated and actual cost ({@link CostBreakdown}) of every recorded
 * operation.
 *
 * <p>Keys are schema coordinates, so the maps are bounded by the schema size; as a safety net no more
 * than {@code maxCoordinates} coordinates are tracked per map and new ones beyond that are ignored.
 */
public final class ListSizeRecorder implements ListSizeObserver {

    /** Default limit on tracked coordinates. */
    public static final int DEFAULT_MAX_COORDINATES = 10_000;

    private final int maxCoordinates;
    private final ConcurrentHashMap<String, Sizes> sizes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CostDelta> costs = new ConcurrentHashMap<>();
    private final LongAdder operations = new LongAdder();

    /** Creates a recorder tracking at most {@link #DEFAULT_MAX_COORDINATES} coordinates. */
    public ListSizeRecorder() {
        this(DEFAULT_MAX_COORDINATES);
    }

    /**
     * Creates a recorder.
     *
     * @param maxCoordinates most coordinates tracked per map, at least 1
     */
    public ListSizeRecorder(int maxCoordinates) {
        if (maxCoordinates < 1) {
            throw new IllegalArgumentException("maxCoordinates must be at least 1, got " + maxCoordinates);
        }
        this.maxCoordinates = maxCoordinates;
    }

    /**
     * Records a list length for a coordinate whose estimate used {@code assumedSize} or the default
     * list size.
     *
     * @param coordinate {@code Type.field}
     * @param length the returned length
     */
    @Override
    public void recordAssumed(String coordinate, long length) {
        Sizes entry = entry(sizes, coordinate, Sizes::new);
        if (entry != null) {
            entry.assumed.record(length);
        }
    }

    /**
     * Records a list length for a coordinate whose estimate used a slicing argument.
     *
     * @param coordinate {@code Type.field}
     * @param requested the size the slicing argument asked for
     * @param length the returned length
     */
    @Override
    public void recordSliced(String coordinate, long requested, long length) {
        Sizes entry = entry(sizes, coordinate, Sizes::new);
        if (entry != null) {
            entry.slicedSamples.increment();
            entry.requested.add(Math.max(0, requested));
            entry.returned.add(Math.max(0, length));
        }
    }

    /**
     * Records the per-coordinate estimated and actual cost of one executed operation.
     *
     * @param estimated the estimate's breakdown
     * @param actual the actual cost's breakdown
     */
    public void recordCosts(CostBreakdown estimated, CostBreakdown actual) {
        operations.increment();
        Set<String> coordinates = new HashSet<>(estimated.entries().keySet());
        coordinates.addAll(actual.entries().keySet());
        for (String coordinate : coordinates) {
            CostDelta entry = entry(costs, coordinate, CostDelta::new);
            if (entry == null) {
                continue;
            }
            CostBreakdown.Entry e = estimated.entries().get(coordinate);
            CostBreakdown.Entry a = actual.entries().get(coordinate);
            entry.operations.increment();
            entry.estimated.add(e == null ? 0 : e.cost());
            entry.actual.add(a == null ? 0 : a.cost());
        }
    }

    /**
     * Returns the list-size observations, by coordinate.
     *
     * @return read-only map sorted by coordinate; the entries keep updating
     */
    public Map<String, Sizes> sizes() {
        return Collections.unmodifiableMap(new TreeMap<>(sizes));
    }

    /**
     * Returns the estimated-versus-actual cost totals, by coordinate.
     *
     * @return read-only map sorted by coordinate
     */
    public Map<String, CostDelta> costs() {
        return Collections.unmodifiableMap(new TreeMap<>(costs));
    }

    /**
     * Returns the number of operations recorded with {@link #recordCosts}.
     *
     * @return the operation count
     */
    public long operations() {
        return operations.sum();
    }

    /**
     * Returns the limit on tracked coordinates.
     *
     * @return the limit
     */
    public int maxCoordinates() {
        return maxCoordinates;
    }

    /** Forgets everything recorded. */
    public void reset() {
        sizes.clear();
        costs.clear();
        operations.reset();
    }

    private <T> @Nullable T entry(ConcurrentHashMap<String, T> map, String coordinate, Supplier<T> create) {
        T existing = map.get(coordinate);
        if (existing != null) {
            return existing;
        }
        if (map.size() >= maxCoordinates) {
            return null;
        }
        return map.computeIfAbsent(coordinate, c -> create.get());
    }

    /** List-size observations for one coordinate. */
    public static final class Sizes {
        private final Log2Histogram assumed = new Log2Histogram();
        private final LongAdder slicedSamples = new LongAdder();
        private final LongAdder requested = new LongAdder();
        private final LongAdder returned = new LongAdder();

        Sizes() {}

        /**
         * Returns the lengths returned where the estimate used {@code assumedSize} or the default list size.
         *
         * @return the histogram
         */
        public Log2Histogram assumed() {
            return assumed;
        }

        /**
         * Returns the number of observations where the estimate used a slicing argument.
         *
         * @return the count
         */
        public long slicedSamples() {
            return slicedSamples.sum();
        }

        /**
         * Returns the sum of the sizes requested through slicing arguments.
         *
         * @return the total
         */
        public long requestedTotal() {
            return requested.sum();
        }

        /**
         * Returns the sum of the lengths returned where a slicing argument was used.
         *
         * @return the total
         */
        public long returnedTotal() {
            return returned.sum();
        }
    }

    /** Estimated and actual inclusive cost of one coordinate, summed over recorded operations. */
    public static final class CostDelta {
        private final LongAdder operations = new LongAdder();
        private final DoubleAdder estimated = new DoubleAdder();
        private final DoubleAdder actual = new DoubleAdder();

        CostDelta() {}

        /**
         * Returns the number of recorded operations that selected the coordinate.
         *
         * @return the count
         */
        public long operations() {
            return operations.sum();
        }

        /**
         * Returns the summed estimated inclusive cost.
         *
         * @return points
         */
        public double estimated() {
            return estimated.sum();
        }

        /**
         * Returns the summed actual inclusive cost.
         *
         * @return points
         */
        public double actual() {
            return actual.sum();
        }

        /**
         * Returns {@code estimated − actual}: positive when the estimate over-charged.
         *
         * @return points
         */
        public double delta() {
            return estimated() - actual();
        }
    }
}
