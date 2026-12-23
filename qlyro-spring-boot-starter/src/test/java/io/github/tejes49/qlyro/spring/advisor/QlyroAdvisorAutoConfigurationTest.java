package io.github.tejes49.qlyro.spring.advisor;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionInput;
import io.github.tejes49.qlyro.core.advisor.Advisor;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
import io.github.tejes49.qlyro.core.engine.QlyroReport;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.QlyroProperties;
import io.github.tejes49.qlyro.spring.TestBookstore;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;

class QlyroAdvisorAutoConfigurationTest {

    private static final String FEATURED = "{ featured { name } }";

    private final ApplicationContextRunner defaults = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QlyroAutoConfiguration.class, GraphQlAutoConfiguration.class))
            .withBean(RuntimeWiringConfigurer.class, () -> TestBookstore.wiring(new AtomicInteger()));

    private final ApplicationContextRunner runner = defaults.withPropertyValues("qlyro.advisor.enabled=true");

    private static QlyroReport execute(AssertableApplicationContext context, String query) {
        ExecutionInput input = ExecutionInput.newExecutionInput(query).build();
        context.getBean(GraphQlSource.class).graphQl().execute(input);
        return input.getGraphQLContext().get(QlyroContextKeys.REPORT);
    }

    @Test
    void isOffByDefaultAndRecordsNothing() {
        defaults.withPropertyValues("qlyro.advisor.log-interval=1s").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ListSizeRecorder.class);
            assertThat(context).doesNotHaveBean(QlyroAdvisor.class);
            assertThat(context).doesNotHaveBean(QlyroAdvisorLogSummary.class);

            QlyroReport report = execute(context, FEATURED);

            // no recorder: the request path is the same as without the advisor (no breakdowns)
            assertThat(report.estimate().breakdown()).isNull();
            assertThat(report.actual().breakdown()).isNull();
        });
    }

    @Test
    void recordsObservedSizesWhenEnabled() {
        runner.withPropertyValues("qlyro.advisor.min-samples=3").run(context -> {
            assertThat(context).hasSingleBean(ListSizeRecorder.class);
            assertThat(context).hasSingleBean(QlyroAdvisor.class);
            assertThat(context).doesNotHaveBean(QlyroAdvisorLogSummary.class);

            for (int i = 0; i < 3; i++) {
                execute(context, FEATURED);
            }

            QlyroAdvisor advisor = context.getBean(QlyroAdvisor.class);
            assertThat(advisor.recorder()
                            .sizes()
                            .get("Query.featured")
                            .assumed()
                            .count())
                    .isEqualTo(3);
            // the test data has 4 featured products: p95 7 (bucket 4-7) x 1.25 = 8.75 -> 10
            assertThat(advisor.sdl()).contains("featured: [Product!]! @listSize(assumedSize: 10)\n");
            assertThat(advisor.defaultListSize()).isEqualTo(50);
        });
    }

    @Test
    void disabledAdvisorRecordsNothingAndAddsNoWork() {
        defaults.withPropertyValues("qlyro.advisor.enabled=false", "qlyro.advisor.log-interval=1s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ListSizeRecorder.class);
                    assertThat(context).doesNotHaveBean(QlyroAdvisor.class);
                    assertThat(context).doesNotHaveBean(QlyroAdvisorLogSummary.class);

                    QlyroReport report = execute(context, FEATURED);

                    // without a recorder the instrumentation computes no per-coordinate breakdown
                    assertThat(report.estimate().breakdown()).isNull();
                    assertThat(report.actual().breakdown()).isNull();
                });
    }

    @Test
    void defaultsMatchTheCoreAdvisor() {
        QlyroProperties.Advisor settings = new QlyroProperties().getAdvisor();

        assertThat(settings.isEnabled()).isFalse();
        assertThat(settings.getMinSamples()).isEqualTo(Advisor.DEFAULT_MIN_SAMPLES);
        assertThat(settings.getHeadroom()).isEqualTo(Advisor.DEFAULT_HEADROOM);
        assertThat(settings.getLogInterval()).isNull();
    }

    @Test
    void bindsTheAdvisorSettings() {
        runner.withPropertyValues("qlyro.advisor.min-samples=7", "qlyro.advisor.headroom=1.5")
                .run(context -> {
                    QlyroAdvisor advisor = context.getBean(QlyroAdvisor.class);
                    assertThat(advisor.advisor().minSamples()).isEqualTo(7);
                    assertThat(advisor.advisor().headroom()).isEqualTo(1.5);
                });
    }

    @Test
    void rejectsInvalidSettings() {
        runner.withPropertyValues("qlyro.advisor.headroom=0.5")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("headroom must be a finite number of at least 1"));
        runner.withPropertyValues("qlyro.advisor.min-samples=0")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("minSamples must be at least 1"));
        runner.withPropertyValues("qlyro.advisor.log-interval=0s")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("qlyro.advisor.log-interval must be positive"));
    }

    @Test
    void logsASummaryOnlyWhenAnIntervalIsSet() {
        runner.withPropertyValues("qlyro.advisor.log-interval=1h", "qlyro.advisor.min-samples=1")
                .run(context -> {
                    QlyroAdvisorLogSummary summary = context.getBean(QlyroAdvisorLogSummary.class);
                    assertThat(summary.isRunning()).isTrue();
                    assertThat(summary.summary())
                            .isEqualTo("QLYRO advisor: 0 operations observed, 0 list fields tracked, "
                                    + "no @listSize changes suggested");

                    execute(context, FEATURED);

                    assertThat(summary.summary())
                            .isEqualTo("QLYRO advisor: 1 operations observed, 1 list fields tracked, suggested: "
                                    + "Query.featured 50 -> 10 OVER_ESTIMATING (see /actuator/qlyro/sdl)");
                    summary.stop();
                    assertThat(summary.isRunning()).isFalse();
                    summary.stop(); // idempotent
                });
    }
}
