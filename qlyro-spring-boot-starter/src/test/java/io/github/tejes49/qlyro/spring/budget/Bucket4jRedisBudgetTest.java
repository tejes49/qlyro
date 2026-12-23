package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.lettuce.core.RedisClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The Redis budget's circuit breaker and failure policies, without Redis (shared buckets: {@code RedisBudgetIT}). */
class Bucket4jRedisBudgetTest {

    private static final BudgetPolicyResolver GLOBAL = BudgetPolicyResolver.global(new BudgetPolicy(1000, 50));
    private static final Duration WINDOW = Duration.ofSeconds(30);

    /** In-memory stand-in for Redis that counts calls and can fail or block. */
    static final class FakeRedis implements RedisBuckets {
        final AtomicInteger calls = new AtomicInteger();
        final Map<String, Long> buckets = new ConcurrentHashMap<>();
        volatile boolean down;
        volatile @Nullable CountDownLatch entered;
        volatile @Nullable CountDownLatch release;

        private void enter() {
            calls.incrementAndGet();
            CountDownLatch gate = release;
            if (gate != null) {
                CountDownLatch signal = entered;
                if (signal != null) {
                    signal.countDown();
                }
                try {
                    gate.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (down) {
                throw new IllegalStateException("Redis is down");
            }
        }

        @Override
        public BudgetDecision consume(String clientKey, BudgetPolicy policy, long points) {
            enter();
            long available = buckets.computeIfAbsent(clientKey, key -> policy.capacity());
            if (available < points) {
                return BudgetDecision.rejected(available, 1);
            }
            buckets.put(clientKey, available - points);
            return BudgetDecision.consumed(available - points);
        }

        @Override
        public void refund(String clientKey, BudgetPolicy policy, long points) {
            enter();
            buckets.merge(clientKey, points, (a, b) -> Math.min(policy.capacity(), a + b));
        }

        @Override
        public long available(String clientKey, BudgetPolicy policy) {
            enter();
            return buckets.getOrDefault(clientKey, policy.capacity());
        }

        @Override
        public void close() {}
    }

    private final FakeRedis redis = new FakeRedis();
    private final AtomicLong now = new AtomicLong(1_000_000_000_000L);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(Bucket4jRedisBudget.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private Bucket4jRedisBudget budget(RedisFailurePolicy onFailure) {
        return new Bucket4jRedisBudget(
                redis, GLOBAL, new Bucket4jRedisBudget.Options(Duration.ofSeconds(1), WINDOW, onFailure), now::get);
    }

    private void advance(Duration duration) {
        now.addAndGet(duration.toNanos());
    }

    private long count(Level level) {
        return logs.list.stream().filter(event -> event.getLevel() == level).count();
    }

    @Test
    void usesRedisWhileItWorks() {
        Bucket4jRedisBudget budget = budget(RedisFailurePolicy.OPEN);

        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.consumed(838));
        budget.refund("a", 120);

        assertThat(budget.snapshot("a")).contains(new BudgetSnapshot(1000, 958, 50));
        assertThat(budget.isAvailable()).isTrue();
        assertThat(redis.calls).hasValue(3);
    }

    @Test
    void aFailureOpensTheBreakerAndRedisIsSkippedForTheWindow() {
        Bucket4jRedisBudget budget = budget(RedisFailurePolicy.OPEN);
        redis.down = true;

        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.uncharged(0));
        assertThat(budget.isAvailable()).isFalse();
        assertThat(redis.calls).hasValue(1);

        long start = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.uncharged(0));
            budget.refund("a", 120);
            assertThat(budget.snapshot("a")).isEmpty();
            advance(Duration.ofMillis(29)); // 29 s in total: still inside the window
        }

        assertThat(redis.calls).as("no Redis call inside the window").hasValue(1);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void aSuccessfulProbeAfterTheWindowClosesTheBreaker() {
        Bucket4jRedisBudget budget = budget(RedisFailurePolicy.OPEN);
        redis.down = true;
        budget.tryConsume("a", 162);

        redis.down = false;
        advance(WINDOW);

        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.consumed(838));
        assertThat(budget.isAvailable()).isTrue();
        assertThat(redis.calls).hasValue(2);
        budget.refund("a", 120);
        assertThat(redis.calls).hasValue(3);
        assertThat(count(Level.WARN)).isEqualTo(1);
        assertThat(count(Level.INFO)).isEqualTo(1);
    }

    @Test
    void aFailedProbeReopensTheBreakerForAnotherWindow() {
        Bucket4jRedisBudget budget = budget(RedisFailurePolicy.OPEN);
        redis.down = true;
        budget.tryConsume("a", 162);

        advance(WINDOW);
        budget.tryConsume("a", 162); // the probe fails
        assertThat(redis.calls).hasValue(2);

        advance(WINDOW.minusSeconds(1));
        budget.tryConsume("a", 162);
        assertThat(redis.calls).as("skipped: new window not over").hasValue(2);

        advance(Duration.ofSeconds(1));
        budget.tryConsume("a", 162);
        assertThat(redis.calls).as("probed again").hasValue(3);
        assertThat(budget.isAvailable()).isFalse();
        assertThat(count(Level.WARN)).as("one WARN per outage, not per failure").isEqualTo(1);
        assertThat(count(Level.INFO)).isZero();
    }

    @Test
    void onlyOneRequestProbesAtATime() throws Exception {
        Bucket4jRedisBudget budget = budget(RedisFailurePolicy.OPEN);
        redis.down = true;
        budget.tryConsume("a", 1);
        redis.down = false;
        advance(WINDOW);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        redis.entered = entered;
        redis.release = release;
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            Future<BudgetDecision> probe = pool.submit(() -> budget.tryConsume("a", 162));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            List<Future<BudgetDecision>> others = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                others.add(pool.submit(() -> budget.tryConsume("a", 162)));
            }
            for (Future<BudgetDecision> other : others) {
                // served by the failure policy at once, while the probe is still in Redis
                assertThat(other.get(2, TimeUnit.SECONDS)).isEqualTo(BudgetDecision.uncharged(0));
            }
            assertThat(redis.calls).as("1 failure + 1 probe").hasValue(2);

            release.countDown();
            assertThat(probe.get(5, TimeUnit.SECONDS)).isEqualTo(BudgetDecision.consumed(838));
            assertThat(budget.isAvailable()).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void failClosedRejectsWithTheTimeLeftInTheWindow() {
        Bucket4jRedisBudget budget = budget(RedisFailurePolicy.CLOSED);
        redis.down = true;

        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.rejected(0, 30));

        advance(Duration.ofMillis(10_500));
        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.rejected(0, 20));
        assertThat(budget.snapshot("a")).isEmpty();

        advance(Duration.ofSeconds(20)); // window over, but another request is not probing: this one probes
        assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.rejected(0, 30));
        assertThat(redis.calls).hasValue(2);
    }

    @Test
    void validatesOptions() {
        assertThatThrownBy(() -> new Bucket4jRedisBudget.Options(Duration.ZERO, WINDOW, RedisFailurePolicy.OPEN))
                .hasMessageContaining("qlyro.budget.redis.timeout");
        assertThatThrownBy(() ->
                        new Bucket4jRedisBudget.Options(Duration.ofSeconds(1), Duration.ZERO, RedisFailurePolicy.OPEN))
                .hasMessageContaining("retry-after-failure");
        assertThat(Bucket4jRedisBudget.Options.defaults())
                .isEqualTo(new Bucket4jRedisBudget.Options(
                        Duration.ofSeconds(1), Duration.ofSeconds(30), RedisFailurePolicy.OPEN));
    }

    @Test
    void anUnreachableRedisCostsOneBoundedWaitThenNothing() {
        RedisClient client = RedisClient.create("redis://127.0.0.1:1");
        Bucket4jRedisBudget.Options options =
                new Bucket4jRedisBudget.Options(Duration.ofMillis(500), WINDOW, RedisFailurePolicy.OPEN);
        try (Bucket4jRedisBudget budget = new Bucket4jRedisBudget(client, GLOBAL, "qlyro:bucket:", options)) {
            long start = System.nanoTime();
            assertThat(budget.tryConsume("a", 162)).isEqualTo(BudgetDecision.uncharged(0));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));

            start = System.nanoTime();
            for (int i = 0; i < 100; i++) {
                budget.tryConsume("a", 162);
                budget.refund("a", 120);
                assertThat(budget.snapshot("a")).isEmpty();
            }
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(500));
            assertThat(budget.isAvailable()).isFalse();
        } finally {
            client.shutdown();
        }
    }

    @Test
    void connectsInTheBackgroundWithoutBlockingCreation() {
        RedisClient client = RedisClient.create("redis://127.0.0.1:1");
        try {
            long start = System.nanoTime();
            new Bucket4jRedisBudget(client, GLOBAL, "qlyro:bucket:").close();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        } finally {
            client.shutdown();
        }
    }
}
