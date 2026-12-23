package io.github.tejes49.qlyro.spring.budget;

import graphql.GraphQL;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.QlyroProperties;
import io.github.tejes49.qlyro.spring.web.ClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.HeaderClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.PrincipalClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.RemoteAddressClientKeyResolver;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.util.ClassUtils;

/**
 * Per-client points budgets (CLAUDE.md §9 Phase 5), active when {@code qlyro.budget.enabled=true}.
 *
 * <p>Registers a {@link CostBudget} ({@link Bucket4jLocalBudget} for {@code qlyro.budget.store=local},
 * the default, or {@link Bucket4jRedisBudget} for {@code redis}), the default
 * {@link BudgetPolicyResolver} (every client gets {@code capacity} / {@code restore-rate}) and the
 * {@link ClientKeyResolver} chosen by {@code qlyro.budget.client-key}. Each backs off when the
 * application defines its own. Runs before {@link QlyroAutoConfiguration}, whose no-op budget then backs
 * off.
 *
 * <p>Startup fails when {@code qlyro.max-operation-cost} is greater than {@code qlyro.budget.capacity}
 * (such an operation could never be paid for), and when {@code store=redis} lacks its libraries or a
 * Redis connection: falling back to per-instance buckets would silently multiply every budget.
 */
@AutoConfiguration(
        before = QlyroAutoConfiguration.class,
        afterName = "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration")
@ConditionalOnClass({GraphQL.class, GraphQlSource.class})
@ConditionalOnProperty(prefix = "qlyro", name = "enabled", matchIfMissing = true)
@ConditionalOnProperty(prefix = "qlyro.budget", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(QlyroProperties.class)
public class QlyroBudgetAutoConfiguration {

    private static final String BUCKET4J_LETTUCE = "io.github.bucket4j.redis.lettuce.Bucket4jLettuce";
    private static final String LETTUCE = "io.lettuce.core.RedisClient";

    /** Creates the auto-configuration; invoked by Spring. */
    public QlyroBudgetAutoConfiguration() {}

    /**
     * The default policy: every client gets {@code qlyro.budget.capacity} points, restored at
     * {@code qlyro.budget.restore-rate} points per second.
     *
     * @param properties bound properties
     * @return a global policy resolver
     */
    @Bean
    @ConditionalOnMissingBean
    public BudgetPolicyResolver qlyroBudgetPolicyResolver(QlyroProperties properties) {
        QlyroProperties.Budget budget = properties.getBudget();
        return BudgetPolicyResolver.global(new BudgetPolicy(budget.getCapacity(), budget.getRestoreRate()));
    }

    /**
     * The client-key resolver for {@code header:<name>} and {@code remote-address}. {@code principal} is
     * served by {@link PrincipalClientKeyConfiguration} when Spring Security is present.
     *
     * @param properties bound properties
     * @return the resolver
     * @throws IllegalStateException for {@code principal} without Spring Security, or an unknown value
     */
    @Bean
    @ConditionalOnMissingBean
    public ClientKeyResolver qlyroClientKeyResolver(QlyroProperties properties) {
        String spec = properties.getBudget().getClientKey().trim();
        if (spec.startsWith("header:") && !spec.substring("header:".length()).isBlank()) {
            return new HeaderClientKeyResolver(spec.substring("header:".length()));
        }
        if (spec.equals("remote-address")) {
            return new RemoteAddressClientKeyResolver();
        }
        if (spec.equals("principal")) {
            throw new IllegalStateException(
                    "qlyro.budget.client-key=principal needs Spring Security (spring-security-core) on the class path");
        }
        throw new IllegalStateException("Invalid qlyro.budget.client-key '" + spec
                + "': use header:<name>, principal or remote-address, or define a ClientKeyResolver bean");
    }

    /** {@code qlyro.budget.client-key=principal} with Spring Security on the class path. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.core.context.SecurityContextHolder")
    @ConditionalOnProperty(prefix = "qlyro.budget", name = "client-key", havingValue = "principal")
    static class PrincipalClientKeyConfiguration {

        @Bean
        @ConditionalOnMissingBean
        ClientKeyResolver qlyroPrincipalClientKeyResolver() {
            return new PrincipalClientKeyResolver();
        }
    }

    /** {@code qlyro.budget.store=local} (the default). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "qlyro.budget", name = "store", havingValue = "local", matchIfMissing = true)
    static class LocalBudgetConfiguration {

        @Bean
        @ConditionalOnMissingBean
        CostBudget qlyroLocalCostBudget(QlyroProperties properties, QlyroConfig config, BudgetPolicyResolver policies) {
            checkCapacity(config, properties);
            QlyroProperties.Local local = properties.getBudget().getLocal();
            return new Bucket4jLocalBudget(policies, local.getMaxClients(), local.getIdleTimeout());
        }
    }

    /** {@code qlyro.budget.store=redis}. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "qlyro.budget", name = "store", havingValue = "redis")
    static class RedisBudgetConfiguration {

        @Bean
        @ConditionalOnMissingBean
        CostBudget qlyroRedisCostBudget(
                QlyroProperties properties,
                QlyroConfig config,
                BudgetPolicyResolver policies,
                ConfigurableListableBeanFactory beanFactory) {
            checkCapacity(config, properties);
            @Nullable ClassLoader classLoader = beanFactory.getBeanClassLoader();
            if (!ClassUtils.isPresent(BUCKET4J_LETTUCE, classLoader) || !ClassUtils.isPresent(LETTUCE, classLoader)) {
                throw new IllegalStateException("qlyro.budget.store=redis needs com.bucket4j:bucket4j_jdk17-lettuce"
                        + " and io.lettuce:lettuce-core on the class path");
            }
            QlyroProperties.Redis redis = properties.getBudget().getRedis();
            return RedisBudgets.create(
                    beanFactory,
                    classLoader,
                    policies,
                    redis.getKeyPrefix(),
                    new Bucket4jRedisBudget.Options(
                            redis.getTimeout(), redis.getRetryAfterFailure(), redis.getOnFailure()));
        }
    }

    /** §7.6 startup check: {@code max-operation-cost ≤ capacity}. */
    static void checkCapacity(QlyroConfig config, QlyroProperties properties) {
        long capacity = properties.getBudget().getCapacity();
        if (config.maxOperationCost() > capacity) {
            throw new IllegalStateException("qlyro.max-operation-cost (" + config.maxOperationCost()
                    + ") is greater than qlyro.budget.capacity (" + capacity
                    + "): an operation allowed by the cost limit could never be paid for. Lower"
                    + " qlyro.max-operation-cost or raise qlyro.budget.capacity.");
        }
    }
}
