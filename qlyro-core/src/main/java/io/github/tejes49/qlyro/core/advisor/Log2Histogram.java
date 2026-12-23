package io.github.tejes49.qlyro.core.advisor;

import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/**
 * A thread-safe histogram of non-negative integers with power-of-two buckets: {@code 0}, {@code 1},
 * {@code 2–3}, {@code 4–7}, …, {@code 32768–65535} and {@code ≥ 65536} (18 buckets).
 *
 * <p>Percentiles are reported as the upper bound of the bucket that holds them (for the open last
 * bucket: the largest value recorded), so they never under-state a size. Recording is lock-free
 * ({@link LongAdder} per bucket).
 */
public final class Log2Histogram {

    /** Number of buckets. */
    public static final int BUCKETS = 18;

    /** Smallest value of the last, open bucket. */
    public static final long LAST_BUCKET_START = 65_536;

    private final LongAdder[] counts = new LongAdder[BUCKETS];
    private final LongAdder total = new LongAdder();
    private final LongAccumulator max = new LongAccumulator(Math::max, 0);

    /** Creates an empty histogram. */
    public Log2Histogram() {
        for (int i = 0; i < BUCKETS; i++) {
            counts[i] = new LongAdder();
        }
    }

    /**
     * Returns the bucket of a value: 0 for {@code 0} (and negative values), {@code k} for
     * {@code 2^(k-1) … 2^k − 1}, {@code 17} for {@code ≥ 65536}.
     *
     * @param value the value
     * @return the bucket index, 0 to 17
     */
    public static int bucketOf(long value) {
        if (value <= 0) {
            return 0;
        }
        return Math.min(BUCKETS - 1, 64 - Long.numberOfLeadingZeros(value));
    }

    /**
     * Returns the largest value of a bucket; the last bucket has none and reports
     * {@link Long#MAX_VALUE}.
     *
     * @param bucket the bucket index, 0 to 17
     * @return {@code 0} for bucket 0, {@code 2^bucket − 1} up to bucket 16, {@link Long#MAX_VALUE} for 17
     */
    public static long upperBound(int bucket) {
        if (bucket < 0 || bucket >= BUCKETS) {
            throw new IllegalArgumentException("bucket must be 0 to " + (BUCKETS - 1) + ", got " + bucket);
        }
        return bucket == BUCKETS - 1 ? Long.MAX_VALUE : (1L << bucket) - 1;
    }

    /**
     * Records one value; negative values count as 0.
     *
     * @param value the value
     */
    public void record(long value) {
        long v = Math.max(0, value);
        counts[bucketOf(v)].increment();
        total.increment();
        max.accumulate(v);
    }

    /**
     * Returns the number of values recorded.
     *
     * @return the sample count
     */
    public long count() {
        return total.sum();
    }

    /**
     * Returns the largest value recorded.
     *
     * @return the maximum, 0 when empty
     */
    public long max() {
        return max.get();
    }

    /**
     * Returns the number of values in each bucket.
     *
     * @return 18 counts, bucket 0 first
     */
    public long[] bucketCounts() {
        long[] result = new long[BUCKETS];
        for (int i = 0; i < BUCKETS; i++) {
            result[i] = counts[i].sum();
        }
        return result;
    }

    /**
     * Returns a percentile as the upper bound of the bucket holding it: the first bucket whose
     * cumulative count reaches {@code ceil(quantile × count)}. For the last, open bucket the largest
     * recorded value is returned.
     *
     * @param quantile between 0 (exclusive) and 1 (inclusive), e.g. {@code 0.95}
     * @return the percentile, 0 when empty
     */
    public long percentile(double quantile) {
        if (!(quantile > 0 && quantile <= 1)) {
            throw new IllegalArgumentException("quantile must be in (0, 1], got " + quantile);
        }
        long[] snapshot = bucketCounts();
        long n = 0;
        for (long c : snapshot) {
            n += c;
        }
        if (n == 0) {
            return 0;
        }
        long rank = (long) Math.ceil(quantile * n);
        long cumulative = 0;
        for (int i = 0; i < BUCKETS; i++) {
            cumulative += snapshot[i];
            if (cumulative >= rank) {
                return i == BUCKETS - 1 ? Math.max(LAST_BUCKET_START, max()) : upperBound(i);
            }
        }
        return max();
    }

    /**
     * Returns the median as a bucket upper bound.
     *
     * @return p50
     */
    public long p50() {
        return percentile(0.50);
    }

    /**
     * Returns the 95th percentile as a bucket upper bound.
     *
     * @return p95
     */
    public long p95() {
        return percentile(0.95);
    }

    /**
     * Returns the 99th percentile as a bucket upper bound.
     *
     * @return p99
     */
    public long p99() {
        return percentile(0.99);
    }
}
