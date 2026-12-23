package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionResult;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.QlyroProperties;
import io.github.tejes49.qlyro.spring.TestBookstore;
import io.github.tejes49.qlyro.spring.web.ClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.HeaderClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.PrincipalClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.RemoteAddressClientKeyResolver;
import io.lettuce.core.RedisClient;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.security.core.context.SecurityContextHolder;
import reactor.core.publisher.Mono;

class QlyroBudgetAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class, QlyroBudgetAutoConfiguration.class, GraphQlAutoConfiguration.class));

    private final ApplicationContextRunner enabled = runner.withPropertyValues("qlyro.budget.enabled=true");

    @Configuration(proxyBeanMethods = false)
    static class RedisClientConfiguration {
        @Bean(destroyMethod = "shutdown")
        RedisClient redisClient() {
            return RedisClient.create("redis://127.0.0.1:1"); // never connected in these tests
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Wiring {
        @Bean
        RuntimeWiringConfigurer bookstoreWiring() {
            return TestBookstore.wiring(new AtomicInteger());
        }
    }

    @Test
    void budgetsAreOffByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(CostBudget.class)).isSameAs(NoopBudget.INSTANCE);
            assertThat(context).doesNotHaveBean(ClientKeyResolver.class);
            assertThat(context).doesNotHaveBean(BudgetPolicyResolver.class);
            assertThat(context).doesNotHaveBean(QlyroBudgetAutoConfiguration.class);
        });
    }

    @Test
    void enabledBudgetsAreLocalAndKeyedByTheApiKeyHeaderByDefault() {
        enabled.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(CostBudget.class);
            assertThat(context.getBean(CostBudget.class)).isInstanceOf(Bucket4jLocalBudget.class);
            assertThat(context.getBean(ClientKeyResolver.class))
                    .isInstanceOfSatisfying(
                            HeaderClientKeyResolver.class,
                            resolver -> assertThat(resolver.headerName()).isEqualTo("X-Api-Key"));
            assertThat(context.getBean(BudgetPolicyResolver.class).resolve("anyone"))
                    .isEqualTo(new BudgetPolicy(1000, 50));
            assertThat(context.getBean(CostBudget.class).snapshot("anyone"))
                    .contains(new BudgetSnapshot(1000, 1000, 50));
        });
    }

    @Test
    void bindsTheBudgetProperties() {
        enabled.withPropertyValues(
                        "qlyro.budget.capacity=5000",
                        "qlyro.budget.restore-rate=250",
                        "qlyro.budget.client-key=header:X-Client-Id",
                        "qlyro.budget.anonymous-key=guests",
                        "qlyro.budget.local.max-clients=10",
                        "qlyro.budget.local.idle-timeout=30m",
                        "qlyro.budget.redis.key-prefix=app:qlyro:",
                        "qlyro.budget.redis.timeout=250ms",
                        "qlyro.budget.redis.retry-after-failure=1m",
                        "qlyro.budget.redis.on-failure=closed")
                .run(context -> {
                    QlyroProperties.Budget budget =
                            context.getBean(QlyroProperties.class).getBudget();
                    assertThat(budget.isEnabled()).isTrue();
                    assertThat(budget.getStore()).isEqualTo(QlyroProperties.Store.LOCAL);
                    assertThat(budget.getAnonymousKey()).isEqualTo("guests");
                    assertThat(budget.getLocal().getMaxClients()).isEqualTo(10);
                    assertThat(budget.getLocal().getIdleTimeout()).isEqualTo(Duration.ofMinutes(30));
                    assertThat(budget.getRedis().getKeyPrefix()).isEqualTo("app:qlyro:");
                    assertThat(budget.getRedis().getTimeout()).isEqualTo(Duration.ofMillis(250));
                    assertThat(budget.getRedis().getRetryAfterFailure()).isEqualTo(Duration.ofMinutes(1));
                    assertThat(budget.getRedis().getOnFailure()).isEqualTo(RedisFailurePolicy.CLOSED);
                    assertThat(context.getBean(BudgetPolicyResolver.class).resolve("x"))
                            .isEqualTo(new BudgetPolicy(5000, 250));
                    assertThat(((HeaderClientKeyResolver) context.getBean(ClientKeyResolver.class)).headerName())
                            .isEqualTo("X-Client-Id");
                });
    }

    @Test
    void choosesTheRemoteAddressOrPrincipalResolver() {
        enabled.withPropertyValues("qlyro.budget.client-key=remote-address")
                .run(context -> assertThat(context.getBean(ClientKeyResolver.class))
                        .isInstanceOf(RemoteAddressClientKeyResolver.class));
        enabled.withPropertyValues("qlyro.budget.client-key=principal").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ClientKeyResolver.class);
            assertThat(context.getBean(ClientKeyResolver.class)).isInstanceOf(PrincipalClientKeyResolver.class);
        });
    }

    @Test
    void principalWithoutSpringSecurityFailsStartup() {
        enabled.withPropertyValues("qlyro.budget.client-key=principal")
                .withClassLoader(new FilteredClassLoader(SecurityContextHolder.class))
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .rootCause()
                                .hasMessage(
                                        "qlyro.budget.client-key=principal needs Spring Security (spring-security-core) on the class path"));
    }

    @Test
    void anUnknownClientKeySourceFailsStartup() {
        enabled.withPropertyValues("qlyro.budget.client-key=cookie:session")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageStartingWith("Invalid qlyro.budget.client-key 'cookie:session'"));
        enabled.withPropertyValues("qlyro.budget.client-key=header:")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void startupFailsWhenTheMaximumCostExceedsTheCapacity() {
        enabled.withPropertyValues("qlyro.max-operation-cost=1200", "qlyro.budget.capacity=1000")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessage("qlyro.max-operation-cost (1200) is greater than qlyro.budget.capacity (1000): an"
                                + " operation allowed by the cost limit could never be paid for. Lower"
                                + " qlyro.max-operation-cost or raise qlyro.budget.capacity."));
        enabled.withPropertyValues("qlyro.max-operation-cost=1000", "qlyro.budget.capacity=1000")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void theCapacityIsNotCheckedWhenBudgetsAreOff() {
        runner.withPropertyValues("qlyro.max-operation-cost=1200", "qlyro.budget.capacity=1000")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void redisStoreUsesALettuceClientBean() {
        enabled.withPropertyValues("qlyro.budget.store=redis")
                .withUserConfiguration(RedisClientConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CostBudget.class)).isInstanceOf(Bucket4jRedisBudget.class);
                });
    }

    @Test
    void redisStoreUsesSpringDataRedis() {
        runner.withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class))
                .withPropertyValues("qlyro.budget.enabled=true", "qlyro.budget.store=redis", "spring.data.redis.port=1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CostBudget.class)).isInstanceOf(Bucket4jRedisBudget.class);
                });
    }

    @Test
    void redisStoreWithoutAConnectionFailsStartup() {
        enabled.withPropertyValues("qlyro.budget.store=redis")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageStartingWith("qlyro.budget.store=redis needs a Redis connection"));
    }

    @Test
    void redisStoreWithoutTheLibrariesFailsStartup() {
        enabled.withPropertyValues("qlyro.budget.store=redis")
                .withUserConfiguration(RedisClientConfiguration.class)
                .withClassLoader(new FilteredClassLoader(Bucket4jLettuce.class))
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessage("qlyro.budget.store=redis needs com.bucket4j:bucket4j_jdk17-lettuce"
                                + " and io.lettuce:lettuce-core on the class path"));
    }

    @Test
    void applicationBeansWin() {
        CostBudget own = new CostBudget() {
            @Override
            public BudgetDecision tryConsume(String clientKey, long points) {
                return BudgetDecision.consumed(0);
            }

            @Override
            public void refund(String clientKey, long points) {}

            @Override
            public Optional<BudgetSnapshot> snapshot(String clientKey) {
                return Optional.empty();
            }
        };
        ClientKeyResolver ownKeys = request -> Mono.just("fixed");
        BudgetPolicyResolver ownPolicies = BudgetPolicyResolver.global(new BudgetPolicy(10, 1));
        enabled.withBean(CostBudget.class, () -> own)
                .withBean(ClientKeyResolver.class, () -> ownKeys)
                .withBean(BudgetPolicyResolver.class, () -> ownPolicies)
                .withPropertyValues("qlyro.max-operation-cost=1000000")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CostBudget.class)).isSameAs(own);
                    assertThat(context.getBean(ClientKeyResolver.class)).isSameAs(ownKeys);
                    assertThat(context.getBean(BudgetPolicyResolver.class)).isSameAs(ownPolicies);
                });
    }

    @Test
    void homeIsChargedThroughTheGraphQlSource() {
        // restore 1 point/s so no refill happens while the request runs
        enabled.withUserConfiguration(Wiring.class)
                .withPropertyValues("qlyro.budget.restore-rate=1")
                .run(context -> {
                    ExecutionResult result =
                            context.getBean(GraphQlSource.class).graphQl().execute(TestBookstore.HOME);

                    @SuppressWarnings("unchecked")
                    Map<String, Object> cost =
                            (Map<String, Object>) result.getExtensions().get("cost");
                    assertThat(cost).containsEntry("actual", 42L);
                    assertThat(cost)
                            .extractingByKey("budget")
                            .isEqualTo(Map.of("capacity", 1000L, "remaining", 958L, "restoreRate", 1L));
                });
    }
}
