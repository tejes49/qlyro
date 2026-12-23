package io.github.tejes49.qlyro.spring.actuator;

import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.QlyroProperties;
import io.github.tejes49.qlyro.spring.QlyroSchemaLintRunner;
import io.github.tejes49.qlyro.spring.advisor.QlyroAdvisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link QlyroEndpoint} when Spring Boot Actuator is present and the endpoint is
 * available (enabled and exposed, per {@code management.endpoints.*}).
 */
@AutoConfiguration(after = QlyroAutoConfiguration.class)
@ConditionalOnClass(
        name = {
            "org.springframework.boot.actuate.endpoint.annotation.Endpoint",
            "org.springframework.boot.actuate.autoconfigure.endpoint.condition.ConditionalOnAvailableEndpoint"
        })
@ConditionalOnBean(QlyroConfig.class)
public class QlyroEndpointAutoConfiguration {

    /** Creates the auto-configuration; invoked by Spring. */
    public QlyroEndpointAutoConfiguration() {}

    /**
     * The {@code qlyro} endpoint.
     *
     * @param properties bound properties
     * @param config the core configuration
     * @param lint the lint runner, if any
     * @param advisor the advisor, if enabled
     * @return the endpoint
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnAvailableEndpoint
    public QlyroEndpoint qlyroEndpoint(
            QlyroProperties properties,
            QlyroConfig config,
            ObjectProvider<QlyroSchemaLintRunner> lint,
            ObjectProvider<QlyroAdvisor> advisor) {
        return new QlyroEndpoint(properties, config, lint.getIfUnique(), advisor.getIfUnique());
    }
}
