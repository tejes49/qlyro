package io.github.tejes49.qlyro.spring;

import graphql.GraphQL;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.core.engine.QlyroInstrumentation;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.spring.web.ClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.QlyroWebGraphQlInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlSourceBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.graphql.execution.GraphQlSource;

/**
 * Spring Boot auto-configuration for QLYRO (CLAUDE.md §9 Phase 4). Active when Spring for GraphQL is
 * on the class path and {@code qlyro.enabled} is not {@code false}.
 *
 * <p>Registers {@link QlyroInstrumentation} (Spring Boot adds every {@code Instrumentation} bean to
 * the {@code GraphQlSource}), adds QLYRO's directive definitions to the schema, lints the final schema
 * at startup, and adds the {@code X-Qlyro-Cost} header (plus the client key and rate-limit headers
 * when budgets are enabled, see {@code QlyroBudgetAutoConfiguration}). Each bean backs off when the
 * application defines its own.
 */
@AutoConfiguration(before = GraphQlAutoConfiguration.class)
@ConditionalOnClass({GraphQL.class, GraphQlSource.class})
@ConditionalOnProperty(prefix = "qlyro", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(QlyroProperties.class)
public class QlyroAutoConfiguration {

    /** Creates the auto-configuration; invoked by Spring. */
    public QlyroAutoConfiguration() {}

    /**
     * The core configuration, from {@code qlyro.*}.
     *
     * @param properties bound properties
     * @return the configuration
     */
    @Bean
    @ConditionalOnMissingBean
    public QlyroConfig qlyroConfig(QlyroProperties properties) {
        return properties.toConfig();
    }

    /**
     * The points budget when budgets are off ({@code qlyro.budget.enabled=false}, the default):
     * none. {@code QlyroBudgetAutoConfiguration} supplies the real one when they are on.
     *
     * @return {@link NoopBudget#INSTANCE}
     */
    @Bean
    @ConditionalOnMissingBean
    public CostBudget qlyroCostBudget() {
        return NoopBudget.INSTANCE;
    }

    /**
     * The instrumentation that prices every operation.
     *
     * @param config configuration
     * @param budget points budget
     * @param listeners every {@link QlyroListener} bean, in order
     * @return the instrumentation
     */
    @Bean
    @ConditionalOnMissingBean
    public QlyroInstrumentation qlyroInstrumentation(
            QlyroConfig config, CostBudget budget, ObjectProvider<QlyroListener> listeners) {
        return new QlyroInstrumentation(
                config, budget, listeners.orderedStream().toList());
    }

    /**
     * Adds the {@code @cost} / {@code @listSize} definitions of the configured dialect to the schema
     * files (appended to the application's own).
     *
     * @param properties bound properties
     * @return the customizer
     */
    @Bean
    @ConditionalOnProperty(prefix = "qlyro.schema", name = "register-directives", matchIfMissing = true)
    public GraphQlSourceBuilderCustomizer qlyroDirectivesCustomizer(QlyroProperties properties) {
        String path = properties.getSchema().getDirectiveDialect().resourcePath();
        return builder -> builder.schemaResources(new ClassPathResource(path, QlyroConfig.class.getClassLoader()));
    }

    /**
     * Lints the final schema once all singletons exist.
     *
     * @param graphQlSource the application's GraphQL source
     * @param config configuration (weight overrides)
     * @param properties bound properties ({@code lint.fail-on-error})
     * @return the lint runner
     */
    @Bean
    @ConditionalOnMissingBean
    public QlyroSchemaLintRunner qlyroSchemaLintRunner(
            ObjectProvider<GraphQlSource> graphQlSource, QlyroConfig config, QlyroProperties properties) {
        return new QlyroSchemaLintRunner(
                graphQlSource, config.weights(), properties.getLint().isFailOnError());
    }

    /**
     * Puts the client key into each request's {@code GraphQLContext} (when a {@link ClientKeyResolver}
     * exists: budgets enabled, or an application bean) and adds the cost and rate-limit headers.
     *
     * @param properties bound properties ({@code response.headers}, {@code budget.anonymous-key})
     * @param clientKeys the client-key resolver, if any
     * @return the interceptor
     */
    @Bean
    @ConditionalOnMissingBean
    public QlyroWebGraphQlInterceptor qlyroWebGraphQlInterceptor(
            QlyroProperties properties, ObjectProvider<ClientKeyResolver> clientKeys) {
        return new QlyroWebGraphQlInterceptor(
                properties.getResponse().isHeaders(),
                clientKeys.getIfUnique(),
                properties.getBudget().getAnonymousKey());
    }
}
