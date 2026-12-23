package io.github.tejes49.qlyro.spring.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.budget.Bucket4jLocalBudget;
import io.github.tejes49.qlyro.spring.budget.Bucket4jRedisBudget;
import io.github.tejes49.qlyro.spring.budget.BudgetPolicyResolver;
import io.github.tejes49.qlyro.spring.budget.QlyroBudgetAutoConfiguration;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class RedisBudgetGaugeTest {

    private static final BudgetPolicyResolver GLOBAL = BudgetPolicyResolver.global(new BudgetPolicy(1000, 50));

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class,
                    QlyroBudgetAutoConfiguration.class,
                    QlyroMetricsAutoConfiguration.class,
                    GraphQlAutoConfiguration.class))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withPropertyValues("qlyro.budget.enabled=true");

    @Test
    void reportsOneWhileRedisIsUsedAndZeroWhileTheBreakerIsOpen() {
        MeterRegistry registry = new SimpleMeterRegistry();
        RedisClient client = RedisClient.create(RedisURI.create("redis://127.0.0.1:1"));
        Bucket4jRedisBudget.Options options = new Bucket4jRedisBudget.Options(
                Duration.ofMillis(300),
                Duration.ofSeconds(30),
                io.github.tejes49.qlyro.spring.budget.RedisFailurePolicy.OPEN);
        try (Bucket4jRedisBudget budget = new Bucket4jRedisBudget(client, GLOBAL, "qlyro:bucket:", options)) {
            assertThat(RedisBudgetGauge.register(registry, budget)).isTrue();
            assertThat(registry.get(RedisBudgetGauge.NAME).gauge().value()).isEqualTo(1.0);

            budget.tryConsume("a", 1); // Redis unreachable: the breaker opens

            assertThat(registry.get(RedisBudgetGauge.NAME).gauge().value()).isZero();
        } finally {
            client.shutdown();
        }
    }

    @Test
    void otherBudgetsGetNoGauge() {
        MeterRegistry registry = new SimpleMeterRegistry();

        assertThat(RedisBudgetGauge.register(registry, NoopBudget.INSTANCE)).isFalse();
        assertThat(RedisBudgetGauge.register(registry, new Bucket4jLocalBudget(GLOBAL, 10, Duration.ofHours(1))))
                .isFalse();
        assertThat(registry.find(RedisBudgetGauge.NAME).gauge()).isNull();
    }

    @Test
    void theAutoConfigurationRegistersTheGaugeForTheRedisStore() {
        runner.withPropertyValues("qlyro.budget.store=redis")
                .withBean(RedisClient.class, () -> RedisClient.create("redis://127.0.0.1:1"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(MeterRegistry.class)
                                    .get(RedisBudgetGauge.NAME)
                                    .gauge()
                                    .value())
                            .isEqualTo(1.0);
                });
    }

    @Test
    void theLocalStoreWorksWithoutLettuceAndHasNoGauge() {
        runner.withClassLoader(new FilteredClassLoader(AbstractRedisClient.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RedisBudgetGauge.class);
                    assertThat(context.getBean(MeterRegistry.class)
                                    .find(RedisBudgetGauge.NAME)
                                    .gauge())
                            .isNull();
                });
    }
}
