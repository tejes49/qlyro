package io.github.tejes49.qlyro.spring.advisor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.advisor.Advisor;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.graphql.execution.GraphQlSource;

class QlyroAdvisorLogSummaryTest {

    @Test
    void logsAtTheConfiguredInterval() {
        QlyroAdvisor advisor = new QlyroAdvisor(
                new StaticListableBeanFactory().getBeanProvider(GraphQlSource.class),
                QlyroConfig.defaults(),
                new ListSizeRecorder(),
                new Advisor(1, 1.25));
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger(QlyroAdvisorLogSummary.class);
        logger.addAppender(logs);
        QlyroAdvisorLogSummary summary = new QlyroAdvisorLogSummary(advisor, Duration.ofMillis(20));
        try {
            summary.start();
            summary.start(); // already running: no second scheduler

            await().atMost(Duration.ofSeconds(5)).until(() -> logs.list.size() >= 2);

            assertThat(logs.list.get(0).getFormattedMessage())
                    .isEqualTo("QLYRO advisor: 0 operations observed, 0 list fields tracked, "
                            + "no @listSize changes suggested");
            assertThat(advisor.sdl()).isEqualTo("# QLYRO advisor: no GraphQL schema available.\n");
            assertThat(advisor.suggestions()).isEmpty();
        } finally {
            summary.stop();
            logger.detachAppender(logs);
        }
    }
}
