package io.github.tejes49.qlyro.core.advisor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.tejes49.qlyro.core.calc.CostBreakdown;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class ListSizeRecorderTest {

    @Test
    void keepsAssumedAndSlicedObservationsPerCoordinate() {
        ListSizeRecorder recorder = new ListSizeRecorder();
        recorder.recordAssumed("Query.featured", 3);
        recorder.recordAssumed("Query.featured", 4);
        recorder.recordSliced("Product.reviews", 5, 2);
        recorder.recordSliced("Product.reviews", 5, 0);

        ListSizeRecorder.Sizes featured = recorder.sizes().get("Query.featured");
        assertThat(featured.assumed().count()).isEqualTo(2);
        assertThat(featured.assumed().max()).isEqualTo(4);
        assertThat(featured.slicedSamples()).isZero();
        ListSizeRecorder.Sizes reviews = recorder.sizes().get("Product.reviews");
        assertThat(reviews.assumed().count()).isZero();
        assertThat(reviews.slicedSamples()).isEqualTo(2);
        assertThat(reviews.requestedTotal()).isEqualTo(10);
        assertThat(reviews.returnedTotal()).isEqualTo(2);
        assertThat(recorder.sizes()).containsOnlyKeys("Product.reviews", "Query.featured");
    }

    @Test
    void sumsEstimatedAndActualCostPerCoordinate() {
        ListSizeRecorder recorder = new ListSizeRecorder();
        CostBreakdown estimated = new CostBreakdown(Map.of(
                "Query.featured", new CostBreakdown.Entry(50, 50), "Product.stock", new CostBreakdown.Entry(50, 150)));
        CostBreakdown actual = new CostBreakdown(Map.of(
                "Query.featured", new CostBreakdown.Entry(3, 3), "Product.stock", new CostBreakdown.Entry(3, 9)));

        recorder.recordCosts(estimated, actual);
        recorder.recordCosts(estimated, new CostBreakdown(Map.of()));

        assertThat(recorder.operations()).isEqualTo(2);
        ListSizeRecorder.CostDelta stock = recorder.costs().get("Product.stock");
        assertThat(stock.operations()).isEqualTo(2);
        assertThat(stock.estimated()).isEqualTo(300);
        assertThat(stock.actual()).isEqualTo(9);
        assertThat(stock.delta()).isEqualTo(291);
    }

    @Test
    void tracksNoMoreThanTheMaximumNumberOfCoordinates() {
        ListSizeRecorder recorder = new ListSizeRecorder(3);
        for (int i = 0; i < 100; i++) {
            recorder.recordAssumed("Type.field" + i, i);
            recorder.recordSliced("Other.field" + i, 10, i);
        }
        recorder.recordAssumed("Type.field0", 7); // known coordinates keep recording

        assertThat(recorder.sizes()).hasSize(3).containsKey("Type.field0");
        assertThat(recorder.sizes().get("Type.field0").assumed().count()).isEqualTo(2);
        assertThat(recorder.maxCoordinates()).isEqualTo(3);
        assertThatIllegalArgumentException().isThrownBy(() -> new ListSizeRecorder(0));
    }

    @Test
    void concurrentWritersLoseNothing() throws Exception {
        ListSizeRecorder recorder = new ListSizeRecorder();
        int threads = 16;
        int perThread = 20_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int id = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        recorder.recordAssumed("Query.field" + (i % 8), id);
                        recorder.recordSliced("Query.sliced", 10, 3);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        long assumed = recorder.sizes().values().stream()
                .mapToLong(sizes -> sizes.assumed().count())
                .sum();
        assertThat(assumed).isEqualTo((long) threads * perThread);
        assertThat(recorder.sizes()).hasSize(9);
        assertThat(recorder.sizes().get("Query.sliced").slicedSamples()).isEqualTo((long) threads * perThread);
        assertThat(recorder.sizes().get("Query.sliced").returnedTotal()).isEqualTo(3L * threads * perThread);
        assertThat(recorder.sizes().get("Query.field0").assumed().max()).isEqualTo(threads - 1);
    }

    @Test
    void resetForgetsEverything() {
        ListSizeRecorder recorder = new ListSizeRecorder();
        recorder.recordAssumed("Query.featured", 3);
        recorder.recordCosts(new CostBreakdown(Map.of()), new CostBreakdown(Map.of()));

        recorder.reset();

        assertThat(recorder.sizes()).isEmpty();
        assertThat(recorder.costs()).isEmpty();
        assertThat(recorder.operations()).isZero();
    }
}
