package io.github.tejes49.qlyro.spring.metrics;

import graphql.GraphQL;
import io.github.tejes49.qlyro.spring.QlyroProperties;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.graphql.execution.GraphQlSource;

/**
 * Registers {@link MicrometerQlyroListener} when Micrometer is on the class path and a
 * {@link MeterRegistry} bean exists. Runs after Spring Boot's meter registry auto-configuration so
 * that the registry is visible to {@code @ConditionalOnBean}.
 */
@AutoConfiguration(
        afterName = {
            "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
            "org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration"
        })
@ConditionalOnClass({GraphQL.class, GraphQlSource.class, MeterRegistry.class})
@ConditionalOnBean(MeterRegistry.class)
@ConditionalOnProperty(prefix = "qlyro", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(QlyroProperties.class)
public class QlyroMetricsAutoConfiguration {

    /** Creates the auto-configuration; invoked by Spring. */
    public QlyroMetricsAutoConfiguration() {}

    /**
     * The metrics listener.
     *
     * @param registry the meter registry
     * @param properties bound properties ({@code metrics.operation-name-tag})
     * @return the listener
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "qlyro.metrics", name = "enabled", matchIfMissing = true)
    public MicrometerQlyroListener micrometerQlyroListener(MeterRegistry registry, QlyroProperties properties) {
        return new MicrometerQlyroListener(registry, properties.getMetrics().isOperationNameTag());
    }
}
