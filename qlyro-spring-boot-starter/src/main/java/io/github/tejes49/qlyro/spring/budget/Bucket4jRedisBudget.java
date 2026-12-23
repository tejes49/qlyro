package io.github.tejes49.qlyro.spring.budget;

import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import io.lettuce.core.cluster.RedisClusterClient;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link CostBudget} keeping one Bucket4j token bucket per client in Redis, shared by every instance
 * of the application (CLAUDE.md §7.6, {@code qlyro.budget.store=redis}).
 *
 * <p>Uses Bucket4j's compare-and-swap Lettuce proxy manager. Keys are {@code <key-prefix><client key>}
 * (default {@code qlyro:bucket:}) and expire once the bucket would be full again. The connection is
 * opened in the background when the budget is created (the application starts while Redis is down) and
 * closed by {@link #close()}.
 * Every Redis wait (connecting, each bucket operation) is bounded by {@link Options#timeout()}.
 *
 * <p><b>Circuit breaker (D-49e).</b> The first Redis failure opens the breaker for
 * {@link Options#retryAfterFailure()}: during that window Redis is not touched at all and operations
 * follow {@link Options#onFailure()} ({@link RedisFailurePolicy#OPEN}: served uncharged;
 * {@link RedisFailurePolicy#CLOSED}: {@code QLYRO_THROTTLED} with {@code Retry-After} = the time left in
 * the window). After the window one request at a time probes Redis: success closes the breaker, failure
 * opens it for another window; requests arriving while a probe runs follow the failure policy. So an
 * outage costs at most one bounded wait per window, not one per request. A WARN is logged when the
 * breaker opens and an INFO when it closes. While open, refunds are dropped and the snapshot is empty
 * (no budget block, no RateLimit headers).
 */
public final class Bucket4jRedisBudget implements CostBudget, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Bucket4jRedisBudget.class);
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    /**
     * Redis behaviour settings ({@code qlyro.budget.redis.*}).
     *
     * @param timeout longest wait for Redis in one step: opening the connection, or one bucket operation
     * @param retryAfterFailure how long Redis is left alone after a failure before it is tried again
     * @param onFailure what happens to operations while Redis is unavailable
     */
    public record Options(Duration timeout, Duration retryAfterFailure, RedisFailurePolicy onFailure) {

        /**
         * Validates the options.
         *
         * @param timeout positive
         * @param retryAfterFailure positive
         * @param onFailure the failure policy
         */
        public Options {
            Objects.requireNonNull(onFailure, "onFailure");
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("qlyro.budget.redis.timeout must be positive, got " + timeout);
            }
            if (retryAfterFailure.isNegative() || retryAfterFailure.isZero()) {
                throw new IllegalArgumentException(
                        "qlyro.budget.redis.retry-after-failure must be positive, got " + retryAfterFailure);
            }
        }

        /**
         * The defaults: timeout 1 s, retry after failure 30 s, fail open.
         *
         * @return the default options
         */
        public static Options defaults() {
            return new Options(Duration.ofSeconds(1), Duration.ofSeconds(30), RedisFailurePolicy.OPEN);
        }
    }

    private enum Access {
        /** Breaker closed: call Redis. */
        USE,
        /** Breaker open and its window over: this call is the one probe. */
        PROBE,
        /** Breaker open: do not touch Redis. */
        SKIP
    }

    private final RedisBuckets redis;
    private final BudgetPolicyResolver policies;
    private final Options options;
    private final LongSupplier nanoClock;
    private final AtomicBoolean probing = new AtomicBoolean();
    private final Object breaker = new Object();

    private volatile boolean open;
    private volatile long retryAtNanos;

    /**
     * Creates the budget with the default {@link Options}.
     *
     * @param client a Lettuce {@link RedisClient} or {@link RedisClusterClient}
     * @param policies chooses each new bucket's capacity and restore rate
     * @param keyPrefix prefix of the Redis keys
     */
    public Bucket4jRedisBudget(AbstractRedisClient client, BudgetPolicyResolver policies, String keyPrefix) {
        this(client, policies, keyPrefix, Options.defaults());
    }

    /**
     * Creates the budget.
     *
     * @param client a Lettuce {@link RedisClient} or {@link RedisClusterClient}
     * @param policies chooses each new bucket's capacity and restore rate
     * @param keyPrefix prefix of the Redis keys
     * @param options timeouts and failure handling
     */
    public Bucket4jRedisBudget(
            AbstractRedisClient client, BudgetPolicyResolver policies, String keyPrefix, Options options) {
        this(supplierOf(client), policies, keyPrefix, options);
    }

    /**
     * Creates the budget with a client looked up on first use (for example the native client of Spring
     * Data Redis's connection factory, which exists only once that factory has started).
     *
     * @param client supplies a Lettuce {@link RedisClient} or {@link RedisClusterClient}
     * @param policies chooses each new bucket's capacity and restore rate
     * @param keyPrefix prefix of the Redis keys
     * @param options timeouts and failure handling
     */
    public Bucket4jRedisBudget(
            Supplier<AbstractRedisClient> client, BudgetPolicyResolver policies, String keyPrefix, Options options) {
        this(new LettuceRedisBuckets(client, keyPrefix, options.timeout()), policies, options, System::nanoTime);
        redis.connectInBackground();
    }

    /** For tests: any {@link RedisBuckets} and a controllable clock. */
    Bucket4jRedisBudget(RedisBuckets redis, BudgetPolicyResolver policies, Options options, LongSupplier nanoClock) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.options = Objects.requireNonNull(options, "options");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    /**
     * Consumes the points from the client's bucket in Redis, creating a full bucket for a new client.
     *
     * @param clientKey the client's bucket key
     * @param points points to consume
     * @return the decision; while Redis is unavailable, per {@link Options#onFailure()}
     */
    @Override
    public BudgetDecision tryConsume(String clientKey, long points) {
        BudgetPolicy policy = Buckets.policy(policies, clientKey);
        return call(() -> redis.consume(clientKey, policy, points), this::unavailableDecision);
    }

    /**
     * Returns points to the client's bucket (capped at its capacity); dropped while Redis is unavailable.
     *
     * @param clientKey the client's bucket key
     * @param points points to return
     */
    @Override
    public void refund(String clientKey, long points) {
        BudgetPolicy policy = Buckets.policy(policies, clientKey);
        call(
                () -> {
                    redis.refund(clientKey, policy, points);
                    return Boolean.TRUE;
                },
                () -> Boolean.FALSE);
    }

    /**
     * Returns the client's bucket state, reported under the client's current policy.
     *
     * @param clientKey the client's bucket key
     * @return the state; empty while Redis is unavailable
     */
    @Override
    public Optional<BudgetSnapshot> snapshot(String clientKey) {
        BudgetPolicy policy = Buckets.policy(policies, clientKey);
        return call(() -> Optional.of(Buckets.snapshot(policy, redis.available(clientKey, policy))), Optional::empty);
    }

    /**
     * Returns whether Redis is considered available: {@code false} while the circuit breaker is open (the
     * {@code qlyro.budget.redis.available} gauge).
     *
     * @return {@code true} when the breaker is closed
     */
    public boolean isAvailable() {
        return !open;
    }

    /** Closes the connection this budget opened; the client itself belongs to the application. */
    @Override
    public void close() {
        redis.close();
    }

    private <T> T call(Supplier<T> redisCall, Supplier<T> unavailable) {
        Access access = access();
        if (access == Access.SKIP) {
            return unavailable.get();
        }
        try {
            T result = redisCall.get();
            if (access == Access.PROBE) {
                closeBreaker();
            }
            return result;
        } catch (RuntimeException e) {
            openBreaker(e);
            return unavailable.get();
        } finally {
            if (access == Access.PROBE) {
                probing.set(false);
            }
        }
    }

    private Access access() {
        if (!open) {
            return Access.USE;
        }
        if (nanoClock.getAsLong() - retryAtNanos < 0) {
            return Access.SKIP;
        }
        return probing.compareAndSet(false, true) ? Access.PROBE : Access.SKIP;
    }

    private void openBreaker(RuntimeException e) {
        synchronized (breaker) {
            retryAtNanos = nanoClock.getAsLong() + options.retryAfterFailure().toNanos();
            if (!open) {
                open = true;
                log.warn(
                        "QLYRO Redis budget unavailable, not using Redis for {} ({} operations meanwhile): {}",
                        options.retryAfterFailure(),
                        options.onFailure() == RedisFailurePolicy.OPEN ? "serving" : "rejecting",
                        e.toString());
            } else {
                log.debug("QLYRO Redis budget still unavailable", e);
            }
        }
    }

    private void closeBreaker() {
        synchronized (breaker) {
            if (open) {
                open = false;
                log.info("QLYRO Redis budget available again");
            }
        }
    }

    private BudgetDecision unavailableDecision() {
        if (options.onFailure() == RedisFailurePolicy.OPEN) {
            // served without taking points, so it is never refunded, even if Redis is back by then
            return BudgetDecision.uncharged(0);
        }
        long left = retryAtNanos - nanoClock.getAsLong();
        long seconds = left <= 0 ? 1 : left / NANOS_PER_SECOND + (left % NANOS_PER_SECOND == 0 ? 0 : 1);
        return BudgetDecision.rejected(0, Math.max(1, seconds));
    }

    private static Supplier<AbstractRedisClient> supplierOf(AbstractRedisClient client) {
        Objects.requireNonNull(client, "client");
        return () -> client;
    }
}
