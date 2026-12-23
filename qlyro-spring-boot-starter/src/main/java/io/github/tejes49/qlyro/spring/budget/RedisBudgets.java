package io.github.tejes49.qlyro.spring.budget;

import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.lettuce.core.AbstractRedisClient;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.util.ClassUtils;

/**
 * Finds the Redis connection for {@link Bucket4jRedisBudget}. Loaded only once the Bucket4j Lettuce
 * module and Lettuce are known to be on the class path.
 */
final class RedisBudgets {

    private static final String SPRING_DATA_REDIS =
            "org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory";

    private RedisBudgets() {}

    /**
     * A Lettuce {@code RedisClient} / {@code RedisClusterClient} bean if there is exactly one, otherwise
     * the native client of Spring Data Redis's {@link LettuceConnectionFactory}.
     */
    static CostBudget create(
            ListableBeanFactory beanFactory,
            @Nullable ClassLoader classLoader,
            BudgetPolicyResolver policies,
            String keyPrefix,
            Bucket4jRedisBudget.Options options) {
        @Nullable
        AbstractRedisClient client =
                beanFactory.getBeanProvider(AbstractRedisClient.class).getIfUnique();
        if (client != null) {
            return new Bucket4jRedisBudget(client, policies, keyPrefix, options);
        }
        if (ClassUtils.isPresent(SPRING_DATA_REDIS, classLoader)) {
            @Nullable Supplier<AbstractRedisClient> fromSpringData = DataRedis.nativeClient(beanFactory);
            if (fromSpringData != null) {
                return new Bucket4jRedisBudget(fromSpringData, policies, keyPrefix, options);
            }
        }
        throw new IllegalStateException("qlyro.budget.store=redis needs a Redis connection: a Lettuce RedisClient"
                + " or RedisClusterClient bean, or Spring Data Redis with Lettuce"
                + " (spring-boot-starter-data-redis and spring.data.redis.*)");
    }

    /** References Spring Data Redis types; loaded only when Spring Data Redis is present. */
    private static final class DataRedis {

        static @Nullable Supplier<AbstractRedisClient> nativeClient(ListableBeanFactory beanFactory) {
            @Nullable
            LettuceConnectionFactory factory =
                    beanFactory.getBeanProvider(LettuceConnectionFactory.class).getIfUnique();
            // the native client exists once the factory has started: look it up on first use
            return factory == null ? null : factory::getRequiredNativeClient;
        }
    }
}
