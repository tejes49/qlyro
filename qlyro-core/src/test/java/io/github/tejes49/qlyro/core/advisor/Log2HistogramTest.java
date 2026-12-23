package io.github.tejes49.qlyro.core.advisor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class Log2HistogramTest {

    @ParameterizedTest
    @CsvSource({
        "-5, 0",
        "0, 0",
        "1, 1",
        "2, 2",
        "3, 2",
        "4, 3",
        "7, 3",
        "8, 4",
        "15, 4",
        "16, 5",
        "32767, 15",
        "32768, 16",
        "65535, 16",
        "65536, 17",
        "1000000, 17",
        "9223372036854775807, 17"
    })
    void bucketsArePowersOfTwo(long value, int bucket) {
        assertThat(Log2Histogram.bucketOf(value)).isEqualTo(bucket);
    }

    @Test
    void upperBoundsCloseEachBucket() {
        assertThat(Log2Histogram.upperBound(0)).isZero();
        assertThat(Log2Histogram.upperBound(1)).isEqualTo(1);
        assertThat(Log2Histogram.upperBound(2)).isEqualTo(3);
        assertThat(Log2Histogram.upperBound(3)).isEqualTo(7);
        assertThat(Log2Histogram.upperBound(16)).isEqualTo(65_535);
        assertThat(Log2Histogram.upperBound(17)).isEqualTo(Long.MAX_VALUE);
        for (int bucket = 1; bucket < 17; bucket++) {
            assertThat(Log2Histogram.bucketOf(Log2Histogram.upperBound(bucket))).isEqualTo(bucket);
            assertThat(Log2Histogram.bucketOf(Log2Histogram.upperBound(bucket) + 1))
                    .isEqualTo(bucket + 1);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> Log2Histogram.upperBound(18));
        assertThatIllegalArgumentException().isThrownBy(() -> Log2Histogram.upperBound(-1));
    }

    @Test
    void emptyHistogramReportsZero() {
        Log2Histogram histogram = new Log2Histogram();

        assertThat(histogram.count()).isZero();
        assertThat(histogram.max()).isZero();
        assertThat(histogram.p50()).isZero();
        assertThat(histogram.p99()).isZero();
    }

    @Test
    void percentilesAreBucketUpperBounds() {
        Log2Histogram histogram = new Log2Histogram();
        for (int i = 0; i < 94; i++) {
            histogram.record(3); // bucket 2–3
        }
        for (int i = 0; i < 5; i++) {
            histogram.record(6); // bucket 4–7
        }
        histogram.record(40); // bucket 32–63

        assertThat(histogram.count()).isEqualTo(100);
        assertThat(histogram.max()).isEqualTo(40);
        assertThat(histogram.p50()).isEqualTo(3);
        assertThat(histogram.p95()).isEqualTo(7); // rank 95 falls in 4–7
        assertThat(histogram.p99()).isEqualTo(7); // rank 99 is the last 6
        assertThat(histogram.percentile(1.0)).isEqualTo(63);
        assertThat(histogram.bucketCounts()).containsExactly(0, 0, 94, 5, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    @Test
    void exactRankAtABucketEdgeStaysInThatBucket() {
        Log2Histogram histogram = new Log2Histogram();
        for (int i = 0; i < 95; i++) {
            histogram.record(1);
        }
        for (int i = 0; i < 5; i++) {
            histogram.record(100);
        }

        assertThat(histogram.p95()).isEqualTo(1); // rank ceil(0.95 × 100) = 95 is the last 1
        assertThat(histogram.p99()).isEqualTo(127);
    }

    @Test
    void zerosAndNegativeValuesShareTheFirstBucket() {
        Log2Histogram histogram = new Log2Histogram();
        histogram.record(0);
        histogram.record(-3);

        assertThat(histogram.count()).isEqualTo(2);
        assertThat(histogram.max()).isZero();
        assertThat(histogram.p99()).isZero();
    }

    @Test
    void openLastBucketReportsTheLargestValue() {
        Log2Histogram histogram = new Log2Histogram();
        histogram.record(70_000);
        histogram.record(1_000_000);

        assertThat(histogram.p50()).isEqualTo(1_000_000);
        assertThat(histogram.max()).isEqualTo(1_000_000);
    }

    @Test
    void rejectsQuantilesOutsideTheUnitInterval() {
        Log2Histogram histogram = new Log2Histogram();

        assertThatIllegalArgumentException().isThrownBy(() -> histogram.percentile(0));
        assertThatIllegalArgumentException().isThrownBy(() -> histogram.percentile(1.5));
        assertThatIllegalArgumentException().isThrownBy(() -> histogram.percentile(Double.NaN));
    }
}
