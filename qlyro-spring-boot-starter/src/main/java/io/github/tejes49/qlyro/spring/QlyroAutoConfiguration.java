package io.github.tejes49.qlyro.spring;

import graphql.GraphQL;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.advisor.Advisor;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.core.engine.QlyroInstrumentation;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.spring.advisor.QlyroAdvisor;
import io.github.tejes49.qlyro.spring.advisor.QlyroAdvisorLogSummary;
import io.github.tejes49.qlyro.spring.web.ClientKeyResolver;
import io.github.tejes49.qlyro.spring.web.QlyroWebGraphQlInterceptor;
import java.util.Objects;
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
     * @param recorder the advisor's recorder, absent unless {@code qlyro.advisor.enabled=true}
     * @return the instrumentation
     */
    @Bean
    @ConditionalOnMissingBean
    public QlyroInstrumentation qlyroInstrumentation(
            QlyroConfig config,
            CostBudget budget,
            ObjectProvider<QlyroListener> listeners,
            ObjectProvider<ListSizeRecorder> recorder) {
        return new QlyroInstrumentation(
                config, budget, listeners.orderedStream().toList(), recorder.getIfUnique());
    }

    /**
     * Collects observed list sizes for the calibration advisor ({@code qlyro.advisor.enabled=true}; off by
     * default). Bounded by the schema size.
     *
     * @return the recorder
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "qlyro.advisor", name = "enabled", havingValue = "true")
    public ListSizeRecorder qlyroListSizeRecorder() {
        return new ListSizeRecorder();
    }

    /**
     * The calibration advisor for the live schema.
     *
     * @param graphQlSource the application's GraphQL source
     * @param config configuration
     * @param recorder the observations
     * @param properties bound properties ({@code advisor.min-samples}, {@code advisor.headroom})
     * @return the advisor
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "qlyro.advisor", name = "enabled", havingValue = "true")
    public QlyroAdvisor qlyroAdvisor(
            ObjectProvider<GraphQlSource> graphQlSource,
            QlyroConfig config,
            ListSizeRecorder recorder,
            QlyroProperties properties) {
        QlyroProperties.Advisor settings = properties.getAdvisor();
        return new QlyroAdvisor(
                graphQlSource, config, recorder, new Advisor(settings.getMinSamples(), settings.getHeadroom()));
    }

    /**
     * Logs a summary of the suggestions every {@code qlyro.advisor.log-interval} (off by default).
     *
     * @param advisor the advisor
     * @param properties bound properties
     * @return the summary logger
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "qlyro.advisor", name = "enabled", havingValue = "true")
    @ConditionalOnProperty(prefix = "qlyro.advisor", name = "log-interval")
    public QlyroAdvisorLogSummary qlyroAdvisorLogSummary(QlyroAdvisor advisor, QlyroProperties properties) {
        return new QlyroAdvisorLogSummary(
                advisor, Objects.requireNonNull(properties.getAdvisor().getLogInterval()));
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
