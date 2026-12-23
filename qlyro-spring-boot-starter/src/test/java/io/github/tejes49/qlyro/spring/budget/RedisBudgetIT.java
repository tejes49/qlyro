package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.TestBookstore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.testcontainers.containers.GenericContainer;

/**
 * Two application contexts on one Redis share each client's bucket ({@code qlyro.budget.store=redis}):
 * context A connects through a Lettuce {@code RedisClient} bean, context B through Spring Data Redis.
 * Needs Docker ({@code ./mvnw -Pit verify}).
 */
class RedisBudgetIT {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @BeforeAll
    static void startRedis() {
        REDIS.start();
    }

    @AfterAll
    static void stopRedis() {
        REDIS.stop();
    }

    private static String redisUri() {
        return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
    }

    @Configuration(proxyBeanMethods = false)
    static class Bookstore {
        @Bean
        RuntimeWiringConfigurer bookstoreWiring() {
            return TestBookstore.wiring(new AtomicInteger());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class LettuceClient {
        @Bean(destroyMethod = "shutdown")
        RedisClient redisClient() {
            return RedisClient.create(redisUri());
        }
    }

    // restore 1 point/s so the shared balance barely moves while the test runs
    private static final String[] BUDGET = {
        "qlyro.mode=enforce",
        "qlyro.budget.enabled=true",
        "qlyro.budget.store=redis",
        "qlyro.budget.capacity=1000",
        "qlyro.budget.restore-rate=1"
    };

    private final ApplicationContextRunner contextA = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class, QlyroBudgetAutoConfiguration.class, GraphQlAutoConfiguration.class))
            .withUserConfiguration(Bookstore.class, LettuceClient.class)
            .withPropertyValues(BUDGET);

    private final ApplicationContextRunner contextB = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class,
                    QlyroBudgetAutoConfiguration.class,
                    GraphQlAutoConfiguration.class,
                    DataRedisAutoConfiguration.class))
            .withUserConfiguration(Bookstore.class)
            .withPropertyValues(BUDGET)
            .withPropertyValues(
                    "spring.data.redis.host=" + REDIS.getHost(), "spring.data.redis.port=" + REDIS.getMappedPort(6379));

    private static ExecutionResult home(GraphQlSource source, String clientKey) {
        return source.graphQl()
                .execute(ExecutionInput.newExecutionInput(TestBookstore.HOME)
                        .graphQLContext(Map.of(QlyroContextKeys.CLIENT_KEY, clientKey))
                        .build());
    }

    @Test
    void twoApplicationsShareOneBucketPerClient() {
        String client = "shared-client";
        contextA.run(a -> contextB.run(b -> {
            assertThat(a).hasNotFailed();
            assertThat(b).hasNotFailed();
            CostBudget budgetA = a.getBean(CostBudget.class);
            CostBudget budgetB = b.getBean(CostBudget.class);
            assertThat(budgetA).isInstanceOf(Bucket4jRedisBudget.class);
            assertThat(budgetB).isInstanceOf(Bucket4jRedisBudget.class);

            // A charges 162 and refunds 120; B sees the same bucket
            ExecutionResult first = home(a.getBean(GraphQlSource.class), client);
            assertThat(first.getErrors()).isEmpty();
            assertThat(budgetB.snapshot(client).orElseThrow().remaining()).isBetween(958L, 960L);

            // B drains it; A is now throttled
            assertThat(budgetB.tryConsume(client, 900).consumed()).isTrue();
            ExecutionResult throttled = home(a.getBean(GraphQlSource.class), client);
            assertThat(throttled.getErrors())
                    .singleElement()
                    .satisfies(error -> assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.THROTTLED));

            // other clients are unaffected
            assertThat(home(b.getBean(GraphQlSource.class), "other-client").getErrors())
                    .isEmpty();
        }));
    }

    @Test
    void bucketsLiveUnderTheKeyPrefixAndExpire() {
        contextA.withPropertyValues("qlyro.budget.redis.key-prefix=test:qlyro:").run(a -> {
            a.getBean(CostBudget.class).tryConsume("expiring", 100);

            RedisClient client = RedisClient.create(redisUri());
            try (StatefulRedisConnection<String, String> connection = client.connect()) {
                assertThat(connection.sync().exists("test:qlyro:expiring")).isEqualTo(1);
                // 100 points missing at 1 point/s: expires once full again
                assertThat(connection.sync().pttl("test:qlyro:expiring")).isBetween(1L, 100_000L);
            } finally {
                client.shutdown();
            }
        });
    }
}
