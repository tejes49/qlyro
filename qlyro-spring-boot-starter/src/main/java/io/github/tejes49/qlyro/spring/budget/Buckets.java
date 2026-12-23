package io.github.tejes49.qlyro.spring.budget;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import java.time.Duration;
import java.util.Objects;

/** Bucket4j helpers shared by the local and Redis budgets (CLAUDE.md §7.6). */
final class Buckets {

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private Buckets() {}

    /** One bandwidth: capacity {@code C}, greedy refill of {@code R} points per second. */
    static BucketConfiguration configuration(BudgetPolicy policy) {
        return BucketConfiguration.builder()
                .addLimit(limit ->
                        limit.capacity(policy.capacity()).refillGreedy(policy.restoreRate(), Duration.ofSeconds(1)))
                .build();
    }

    /** Resolves a policy, rejecting a resolver that returns {@code null}. */
    static BudgetPolicy policy(BudgetPolicyResolver policies, String clientKey) {
        return Objects.requireNonNull(
                policies.resolve(clientKey), () -> "BudgetPolicyResolver returned null for '" + clientKey + "'");
    }

    /**
     * {@code tryConsumeAndReturnRemaining(points)}; when not consumed, {@code retryAfterSeconds =
     * ceil(nanosToWaitForRefill / 1e9)} (§7.6). Bucket4j refuses to consume 0, so 0 points always pass,
     * uncharged.
     */
    static BudgetDecision consume(Bucket bucket, long points) {
        if (points <= 0) {
            return BudgetDecision.uncharged(Math.max(0, bucket.getAvailableTokens()));
        }
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(points);
        long remaining = Math.max(0, probe.getRemainingTokens());
        return probe.isConsumed()
                ? BudgetDecision.consumed(remaining)
                : BudgetDecision.rejected(remaining, retryAfterSeconds(probe.getNanosToWaitForRefill()));
    }

    /** Adds tokens back; Bucket4j caps them at the capacity. */
    static void refund(Bucket bucket, long points) {
        if (points > 0) {
            bucket.addTokens(points);
        }
    }

    /** The bucket's state under its policy. */
    static BudgetSnapshot snapshot(BudgetPolicy policy, long available) {
        return new BudgetSnapshot(
                policy.capacity(), Math.max(0, Math.min(available, policy.capacity())), policy.restoreRate());
    }

    /**
     * Whole seconds, rounded up, at least 1. A request larger than the capacity can never be paid;
     * Bucket4j then reports {@code Long.MAX_VALUE} nanoseconds, which becomes about 292 years.
     */
    static long retryAfterSeconds(long nanos) {
        if (nanos <= 0) {
            return 1;
        }
        long seconds = nanos / NANOS_PER_SECOND + (nanos % NANOS_PER_SECOND == 0 ? 0 : 1);
        return Math.max(1, seconds);
    }
}
