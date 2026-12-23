package io.github.tejes49.qlyro.spring.budget;

/**
 * What the Redis budget does while Redis is unavailable ({@code qlyro.budget.redis.on-failure}).
 */
public enum RedisFailurePolicy {
    /** Serve operations uncharged (the default): an outage of the rate limiter does not take the API down. */
    OPEN,
    /**
     * Reject operations with {@code QLYRO_THROTTLED}; {@code Retry-After} is the time left until Redis is
     * tried again. Measure mode only records a would-throttle.
     */
    CLOSED
}
