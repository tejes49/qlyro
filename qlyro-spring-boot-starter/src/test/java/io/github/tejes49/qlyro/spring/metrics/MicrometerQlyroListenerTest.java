package io.github.tejes49.qlyro.spring.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.language.OperationDefinition.Operation;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import io.github.tejes49.qlyro.core.engine.QlyroReport;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import io.github.tejes49.qlyro.core.event.RejectedEvent;
import io.github.tejes49.qlyro.core.event.ThrottledEvent;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class MicrometerQlyroListenerTest {

    private static final OperationInfo HOME = new OperationInfo(Operation.QUERY, "Home", "client-1");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerQlyroListener listener = new MicrometerQlyroListener(registry, false);

    private static QlyroReport report(
            OperationInfo operation, @Nullable Double actual, List<QlyroErrorType> violations, boolean executed) {
        return new QlyroReport(
                operation,
                Mode.ENFORCE,
                CostModelKind.FEDERATION,
                1000,
                new CostResult(162, List.of(), null),
                actual == null ? null : new CostResult(actual, List.of(), null),
                violations,
                executed,
                0,
                0,
                null,
                0);
    }

    @Test
    void recordsEstimatedActualAndDeltaTaggedByTypeAndOutcome() {
        listener.onCompleted(report(HOME, 42.0, List.of(), true));

        DistributionSummary estimated = registry.get("qlyro.cost.estimated")
                .tag("operation.type", "query")
                .tag("outcome", "allowed")
                .summary();
        assertThat(estimated.count()).isEqualTo(1);
        assertThat(estimated.totalAmount()).isEqualTo(162);
        assertThat(estimated.getId().getBaseUnit()).isEqualTo("points");
        assertThat(registry.get("qlyro.cost.actual").summary().totalAmount()).isEqualTo(42);
        assertThat(registry.get("qlyro.cost.delta").summary().totalAmount()).isEqualTo(120);
        assertThat(estimated.getId().getTags())
                .extracting(tag -> tag.getKey())
                .containsExactlyInAnyOrder("operation.type", "outcome");
    }

    @Test
    void rejectedAndWouldRejectOutcomesHaveNoActualCost() {
        listener.onCompleted(report(HOME, null, List.of(QlyroErrorType.COST_LIMIT_EXCEEDED), false));
        listener.onCompleted(report(HOME, 42.0, List.of(QlyroErrorType.COST_LIMIT_EXCEEDED), true));

        assertThat(registry.get("qlyro.cost.estimated")
                        .tag("outcome", "rejected")
                        .summary()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("qlyro.cost.estimated")
                        .tag("outcome", "would_reject")
                        .summary()
                        .count())
                .isEqualTo(1);
        assertThat(registry.find("qlyro.cost.actual").tag("outcome", "rejected").summary())
                .isNull();
    }

    @Test
    void operationsWithoutAnEstimateAreNotRecorded() {
        listener.onCompleted(new QlyroReport(
                HOME, Mode.ENFORCE, CostModelKind.FEDERATION, 1000, null, null, List.of(), false, 0, 0, null, 0));

        assertThat(registry.find("qlyro.cost.estimated").summary()).isNull();
    }

    @Test
    void countsRejectionsAndThrottlesByReasonAndMode() {
        listener.onRejected(new RejectedEvent(HOME, QlyroErrorType.COST_LIMIT_EXCEEDED, false, Map.of()));
        listener.onRejected(new RejectedEvent(HOME, QlyroErrorType.ANALYSIS_LIMIT, true, Map.of()));
        listener.onThrottled(new ThrottledEvent(HOME, 162, BudgetDecision.rejected(100, 2), false));

        assertThat(registry.get("qlyro.rejections")
                        .tag("reason", "cost_limit_exceeded")
                        .tag("mode", "enforce")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("qlyro.rejections")
                        .tag("reason", "analysis_limit")
                        .tag("mode", "measure")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("qlyro.rejections")
                        .tag("reason", "throttled")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("qlyro.rejections").counters())
                .allSatisfy(
                        counter -> assertThat(counter.getId().getTag("client")).isNull());
    }

    @Test
    void operationNameTagIsOptIn() {
        MicrometerQlyroListener named = new MicrometerQlyroListener(registry, true);

        named.onCompleted(report(HOME, 42.0, List.of(), true));
        named.onCompleted(report(new OperationInfo(Operation.MUTATION, null, "anonymous"), 11.0, List.of(), true));

        assertThat(registry.get("qlyro.cost.estimated")
                        .tag("operation.name", "Home")
                        .summary()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("qlyro.cost.estimated")
                        .tag("operation.name", "anonymous")
                        .tag("operation.type", "mutation")
                        .summary()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void autoConfiguredOnlyWithAMeterRegistry() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        QlyroAutoConfiguration.class,
                        GraphQlAutoConfiguration.class,
                        QlyroMetricsAutoConfiguration.class));

        runner.run(context -> assertThat(context).doesNotHaveBean(MicrometerQlyroListener.class));
        runner.withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> assertThat(context).hasSingleBean(MicrometerQlyroListener.class));
        runner.withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withPropertyValues("qlyro.metrics.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(MicrometerQlyroListener.class));
    }
}
