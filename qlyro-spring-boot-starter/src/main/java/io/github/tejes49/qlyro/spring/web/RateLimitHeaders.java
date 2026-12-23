package io.github.tejes49.qlyro.spring.web;

import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;

/**
 * Field values of the {@code RateLimit-Policy} and {@code RateLimit} response headers, per IETF
 * draft-ietf-httpapi-ratelimit-headers-12 (CLAUDE.md §7.5, D-48). The quota is the client's bucket of
 * QLYRO cost points; the policy is named {@code "qlyro"}:
 *
 * <pre>
 * RateLimit-Policy: "qlyro";q=1000;w=20      capacity 1000, refills from empty in 20 s (1000 / 50 per s)
 * RateLimit: "qlyro";a=958;w=1;c=42          958 points left, full again in 1 s, this request cost 42
 * </pre>
 */
public final class RateLimitHeaders {

    /** {@code RateLimit-Policy}. */
    public static final String POLICY = "RateLimit-Policy";

    /** {@code RateLimit}. */
    public static final String RATE_LIMIT = "RateLimit";

    /** The policy identifier, a structured-field String. */
    public static final String POLICY_NAME = "qlyro";

    private RateLimitHeaders() {}

    /**
     * The {@code RateLimit-Policy} value: {@code q} = capacity; {@code w} = seconds to refill an empty
     * bucket, rounded up (omitted when the bucket never refills).
     *
     * @param budget the client's bucket
     * @return the field value
     */
    public static String policy(BudgetSnapshot budget) {
        StringBuilder value = new StringBuilder(name()).append(";q=").append(budget.capacity());
        if (budget.restoreRate() > 0) {
            value.append(";w=").append(Math.max(1, ceilDiv(budget.capacity(), budget.restoreRate())));
        }
        return value.toString();
    }

    /**
     * The {@code RateLimit} value: {@code a} = points available; {@code w} = seconds until the bucket is
     * full again, rounded up (omitted when it never refills); {@code c} = points this request finally
     * cost (charged minus refunded), only when it cost something.
     *
     * @param budget the client's bucket after the request
     * @param cost points the request cost, 0 when it was not charged
     * @return the field value
     */
    public static String rateLimit(BudgetSnapshot budget, long cost) {
        StringBuilder value = new StringBuilder(name()).append(";a=").append(budget.remaining());
        if (budget.restoreRate() > 0) {
            long missing = Math.max(0, budget.capacity() - budget.remaining());
            value.append(";w=").append(ceilDiv(missing, budget.restoreRate()));
        }
        if (cost > 0) {
            value.append(";c=").append(cost);
        }
        return value.toString();
    }

    private static String name() {
        return '"' + POLICY_NAME + '"';
    }

    /** {@code Math.ceilDiv} is Java 18+; QLYRO targets 17. Both arguments are non-negative. */
    private static long ceilDiv(long dividend, long divisor) {
        return dividend / divisor + (dividend % divisor == 0 ? 0 : 1);
    }
}
