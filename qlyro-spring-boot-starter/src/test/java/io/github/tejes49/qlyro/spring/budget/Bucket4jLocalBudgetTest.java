package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.benmanes.caffeine.cache.Ticker;
import io.github.bucket4j.TimeMeter;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class Bucket4jLocalBudgetTest {

    private static final BudgetPolicyResolver GLOBAL = BudgetPolicyResolver.global(new BudgetPolicy(1000, 50));
    private static final long SECOND = 1_000_000_000L;

    /** Controllable time for both the buckets (Bucket4j) and the cache (Caffeine). */
    static final class FakeTime implements TimeMeter, Ticker {
        final AtomicLong nanos = new AtomicLong();

        @Override
        public long currentTimeNanos() {
            return nanos.get();
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }

    private final FakeTime time = new FakeTime();

    private Bucket4jLocalBudget budget(long maxClients, Duration idleTimeout) {
        return new Bucket4jLocalBudget(GLOBAL, maxClients, idleTimeout, time, time, Runnable::run);
    }

    private Bucket4jLocalBudget budget() {
        return budget(100, Duration.ofHours(1));
    }

    @Test
    void consumesAndRefundsPerTheWorkedExample() {
        Bucket4jLocalBudget budget = budget();

        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.consumed(838));
        budget.refund("a", 120);

        assertThat(budget.snapshot("a")).contains(new BudgetSnapshot(1000, 958, 50));
    }

    @Test
    void throttlesWithRetryAfterRoundedUp() {
        Bucket4jLocalBudget budget = budget();
        budget.tryConsume("a", 900);

        // 62 points missing at 50/s = 1.24 s -> 2 s (§7.6)
        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.rejected(100, 2));
        assertThat(budget.snapshot("a").orElseThrow().remaining()).isEqualTo(100);

        time.advance(Duration.ofMillis(1240));
        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.consumed(0));
    }

    @Test
    void refillsGreedilyAndRefundsAreCappedAtCapacity() {
        Bucket4jLocalBudget budget = budget();
        budget.tryConsume("a", 1000);

        time.advance(Duration.ofMillis(100));
        assertThat(budget.snapshot("a").orElseThrow().remaining()).isEqualTo(5);

        budget.refund("a", 5000);
        assertThat(budget.snapshot("a").orElseThrow().remaining()).isEqualTo(1000);
    }

    @Test
    void zeroPointsAlwaysPassAndConsumeNothing() {
        Bucket4jLocalBudget budget = budget();
        budget.tryConsume("a", 1000);

        assertThat(budget.tryConsume("a", 0)).isEqualTo(BudgetDecision.uncharged(0));
        budget.refund("a", 0);
        assertThat(budget.snapshot("a").orElseThrow().remaining()).isZero();
    }

    @Test
    void aRequestLargerThanTheCapacityCanNeverBePaid() {
        Bucket4jLocalBudget budget = budget();

        BudgetDecision decision = budget.tryConsume("a", 1001);

        assertThat(decision.consumed()).isFalse();
        assertThat(decision.remaining()).isEqualTo(1000);
        assertThat(decision.retryAfterSeconds()).isEqualTo(Long.MAX_VALUE / SECOND + 1);
    }

    @Test
    void snapshotOfAnUnknownClientIsFullAndCreatesNoBucket() {
        Bucket4jLocalBudget budget = budget();

        assertThat(budget.snapshot("new")).contains(new BudgetSnapshot(1000, 1000, 50));
        assertThat(budget.size()).isZero();
    }

    @Test
    void refundForADroppedBucketIsIgnored() {
        Bucket4jLocalBudget budget = budget();

        budget.refund("never-charged", 100);

        assertThat(budget.size()).isZero();
    }

    @Test
    void evictsBeyondMaxClients() {
        Bucket4jLocalBudget budget = budget(2, Duration.ofHours(1));

        budget.tryConsume("a", 100);
        budget.tryConsume("b", 100);
        budget.tryConsume("c", 100);

        assertThat(budget.size()).isEqualTo(2);
    }

    @Test
    void dropsIdleBucketsWhichComeBackFull() {
        Bucket4jLocalBudget budget = budget(100, Duration.ofMinutes(10));
        budget.tryConsume("a", 1000);
        budget.tryConsume("b", 1000);

        time.advance(Duration.ofMinutes(9));
        budget.tryConsume("b", 1); // keeps "b" alive
        time.advance(Duration.ofMinutes(2));

        assertThat(budget.size()).isEqualTo(1);
        assertThat(budget.snapshot("a").orElseThrow().remaining()).isEqualTo(1000);
    }

    @Test
    void appliesEachClientsOwnPolicy() {
        Bucket4jLocalBudget budget = new Bucket4jLocalBudget(
                key -> key.startsWith("gold-") ? new BudgetPolicy(5000, 250) : new BudgetPolicy(1000, 50),
                100,
                Duration.ofHours(1),
                time,
                time,
                Runnable::run);

        assertThat(budget.tryConsume("gold-1", 4000).consumed()).isTrue();
        assertThat(budget.tryConsume("basic-1", 4000).consumed()).isFalse();
        assertThat(budget.snapshot("gold-1")).contains(new BudgetSnapshot(5000, 1000, 250));
    }

    @Test
    void rejectsInvalidSettingsAndANullPolicy() {
        assertThatThrownBy(() -> new Bucket4jLocalBudget(GLOBAL, 0, Duration.ofHours(1)))
                .hasMessageContaining("max-clients");
        assertThatThrownBy(() -> new Bucket4jLocalBudget(GLOBAL, 1, Duration.ZERO))
                .hasMessageContaining("idle-timeout");
        Bucket4jLocalBudget broken = new Bucket4jLocalBudget(key -> null, 1, Duration.ofHours(1));
        assertThatThrownBy(() -> broken.tryConsume("a", 1)).hasMessageContaining("returned null for 'a'");
    }

    @Test
    void concurrentRequestsOnAFrozenClockConsumeExactlyTheCapacity() throws Exception {
        Bucket4jLocalBudget budget = budget();

        long consumed = hammer(budget, 7);

        assertThat(consumed).isEqualTo(1000 - 1000 % 7);
        assertThat(budget.snapshot("shared").orElseThrow().remaining()).isEqualTo(1000 % 7);
    }

    @Test
    void concurrentRequestsNeverExceedCapacityPlusRefill() throws Exception {
        Bucket4jLocalBudget budget = new Bucket4jLocalBudget(GLOBAL, 100, Duration.ofHours(1));

        long start = System.nanoTime();
        long consumed = hammer(budget, 3);
        double elapsedSeconds = (System.nanoTime() - start) / (double) SECOND;

        assertThat(consumed)
                .isGreaterThanOrEqualTo(999)
                .isLessThanOrEqualTo(1000 + (long) Math.ceil(50 * elapsedSeconds));
    }

    /** 50 threads × 100 requests of {@code points} each on one key; returns the points consumed. */
    private static long hammer(Bucket4jLocalBudget budget, long points) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(50);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Long>> results = new ArrayList<>();
            for (int t = 0; t < 50; t++) {
                results.add(pool.submit(() -> {
                    start.await();
                    long consumed = 0;
                    for (int i = 0; i < 100; i++) {
                        if (budget.tryConsume("shared", points).consumed()) {
                            consumed += points;
                        }
                    }
                    return consumed;
                }));
            }
            start.countDown();
            long total = 0;
            for (Future<Long> result : results) {
                total += result.get(30, TimeUnit.SECONDS);
            }
            return total;
        } finally {
            pool.shutdownNow();
        }
    }
}
