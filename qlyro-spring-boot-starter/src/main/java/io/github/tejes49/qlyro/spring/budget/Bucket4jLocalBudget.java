package io.github.tejes49.qlyro.spring.budget;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.jspecify.annotations.Nullable;

/**
 * A {@link CostBudget} keeping one Bucket4j token bucket per client in this JVM (CLAUDE.md §7.6,
 * {@code qlyro.budget.store=local}).
 *
 * <p>Buckets live in a Caffeine cache bounded by {@code qlyro.budget.local.max-clients} (least recently
 * used evicted first) and dropped after {@code qlyro.budget.local.idle-timeout} without a request, so
 * memory stays bounded however many client keys arrive. A dropped bucket comes back full. Each
 * instance of the application has its own buckets; use the Redis store to share them.
 */
public final class Bucket4jLocalBudget implements CostBudget {

    private record Entry(Bucket bucket, BudgetPolicy policy) {}

    private final BudgetPolicyResolver policies;
    private final TimeMeter clock;
    private final Cache<String, Entry> buckets;

    /**
     * Creates the budget.
     *
     * @param policies chooses each new bucket's capacity and restore rate
     * @param maxClients most buckets kept, at least 1
     * @param idleTimeout how long an unused bucket is kept, positive
     */
    public Bucket4jLocalBudget(BudgetPolicyResolver policies, long maxClients, Duration idleTimeout) {
        this(policies, maxClients, idleTimeout, TimeMeter.SYSTEM_MILLISECONDS, Ticker.systemTicker(), null);
    }

    /** For tests: controllable bucket clock, cache ticker and cache maintenance executor. */
    Bucket4jLocalBudget(
            BudgetPolicyResolver policies,
            long maxClients,
            Duration idleTimeout,
            TimeMeter clock,
            Ticker ticker,
            @Nullable Executor executor) {
        this.policies = Objects.requireNonNull(policies, "policies");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxClients < 1) {
            throw new IllegalArgumentException("qlyro.budget.local.max-clients must be at least 1, got " + maxClients);
        }
        if (idleTimeout.isNegative() || idleTimeout.isZero()) {
            throw new IllegalArgumentException("qlyro.budget.local.idle-timeout must be positive, got " + idleTimeout);
        }
        Caffeine<Object, Object> builder = Caffeine.newBuilder()
                .maximumSize(maxClients)
                .expireAfterAccess(idleTimeout)
                .ticker(ticker);
        if (executor != null) {
            builder.executor(executor);
        }
        this.buckets = builder.build();
    }

    /**
     * Consumes the points from the client's bucket, creating a full bucket for a new client.
     *
     * @param clientKey the client's bucket key
     * @param points points to consume
     * @return the decision
     */
    @Override
    public BudgetDecision tryConsume(String clientKey, long points) {
        return Buckets.consume(entry(clientKey).bucket(), points);
    }

    /**
     * Returns points to the client's bucket (capped at its capacity). Nothing happens when the bucket was
     * dropped meanwhile: a new one starts full anyway.
     *
     * @param clientKey the client's bucket key
     * @param points points to return
     */
    @Override
    public void refund(String clientKey, long points) {
        Entry entry = buckets.getIfPresent(clientKey);
        if (entry != null) {
            Buckets.refund(entry.bucket(), points);
        }
    }

    /**
     * Returns the client's bucket state; a client without a bucket is reported full, and no bucket is
     * created for it.
     *
     * @param clientKey the client's bucket key
     * @return the state
     */
    @Override
    public Optional<BudgetSnapshot> snapshot(String clientKey) {
        Entry entry = buckets.getIfPresent(clientKey);
        if (entry == null) {
            BudgetPolicy policy = Buckets.policy(policies, clientKey);
            return Optional.of(Buckets.snapshot(policy, policy.capacity()));
        }
        return Optional.of(Buckets.snapshot(entry.policy(), entry.bucket().getAvailableTokens()));
    }

    /** Number of buckets held, after pending evictions; for tests. */
    long size() {
        buckets.cleanUp();
        return buckets.estimatedSize();
    }

    private Entry entry(String clientKey) {
        return buckets.get(clientKey, key -> {
            BudgetPolicy policy = Buckets.policy(policies, key);
            Bucket bucket = Bucket.builder()
                    .addLimit(limit ->
                            limit.capacity(policy.capacity()).refillGreedy(policy.restoreRate(), Duration.ofSeconds(1)))
                    .withCustomTimePrecision(clock)
                    .build();
            return new Entry(bucket, policy);
        });
    }
}
