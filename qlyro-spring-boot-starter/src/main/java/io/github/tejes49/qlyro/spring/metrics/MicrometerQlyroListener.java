package io.github.tejes49.qlyro.spring.metrics;

import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import io.github.tejes49.qlyro.core.engine.QlyroReport;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.core.event.RejectedEvent;
import io.github.tejes49.qlyro.core.event.ThrottledEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.Locale;

/**
 * Records QLYRO's metrics (CLAUDE.md §9 Phase 4):
 *
 * <ul>
 *   <li>{@code qlyro.cost.estimated}, {@code qlyro.cost.actual}, {@code qlyro.cost.delta}
 *       (estimated − actual): distribution summaries in points, tagged {@code operation.type}
 *       ({@code query}, {@code mutation}, {@code subscription}) and {@code outcome} ({@code allowed},
 *       {@code would_reject}, {@code rejected});
 *   <li>{@code qlyro.rejections}: counter tagged {@code reason} ({@code analysis_limit},
 *       {@code slicing_argument_required}, {@code cost_limit_exceeded}, {@code throttled}) and
 *       {@code mode}.
 * </ul>
 *
 * <p>No client-key tag (D-12); {@code operation.name} only when enabled (anonymous operations are
 * tagged {@code anonymous}).
 */
public class MicrometerQlyroListener implements QlyroListener {

    private final MeterRegistry registry;
    private final boolean operationNameTag;

    /**
     * Creates the listener.
     *
     * @param registry where meters are registered
     * @param operationNameTag whether to tag with the operation name
     */
    public MicrometerQlyroListener(MeterRegistry registry, boolean operationNameTag) {
        this.registry = registry;
        this.operationNameTag = operationNameTag;
    }

    /**
     * Counts a rejection (or would-reject).
     *
     * @param event the rejection
     */
    @Override
    public void onRejected(RejectedEvent event) {
        countRejection(event.operation(), event.reason(), event.wouldReject() ? Mode.MEASURE : Mode.ENFORCE);
    }

    /**
     * Counts a throttle (or would-throttle).
     *
     * @param event the throttle
     */
    @Override
    public void onThrottled(ThrottledEvent event) {
        countRejection(
                event.operation(), QlyroErrorType.THROTTLED, event.wouldThrottle() ? Mode.MEASURE : Mode.ENFORCE);
    }

    /**
     * Records estimated, actual and delta cost.
     *
     * @param report the completed operation
     */
    @Override
    public void onCompleted(QlyroReport report) {
        CostResult estimate = report.estimate();
        if (estimate == null) {
            return;
        }
        String outcome = report.rejected() ? "rejected" : report.violations().isEmpty() ? "allowed" : "would_reject";
        Tags tags = operationTags(report.operation()).and("outcome", outcome);
        summary("qlyro.cost.estimated", "Estimated (requested) cost of GraphQL operations", tags)
                .record(report.requested());
        CostResult actual = report.actual();
        if (actual != null) {
            summary("qlyro.cost.actual", "Actual cost of GraphQL operations, measured from the response", tags)
                    .record(actual.points());
            summary("qlyro.cost.delta", "Estimated minus actual cost of GraphQL operations", tags)
                    .record(Math.max(0, report.requested() - actual.points()));
        }
    }

    private void countRejection(OperationInfo operation, QlyroErrorType reason, Mode mode) {
        Counter.builder("qlyro.rejections")
                .description("GraphQL operations that failed a QLYRO check (or would have, in measure mode)")
                .tags(operationTags(operation))
                .tag("reason", reason.name().toLowerCase(Locale.ROOT))
                .tag("mode", mode.name().toLowerCase(Locale.ROOT))
                .register(registry)
                .increment();
    }

    private DistributionSummary summary(String name, String description, Tags tags) {
        return DistributionSummary.builder(name)
                .description(description)
                .baseUnit("points")
                .tags(tags)
                .register(registry);
    }

    private Tags operationTags(OperationInfo operation) {
        Tags tags = Tags.of("operation.type", operation.type().name().toLowerCase(Locale.ROOT));
        if (operationNameTag) {
            String name = operation.name();
            tags = tags.and("operation.name", name == null || name.isEmpty() ? "anonymous" : name);
        }
        return tags;
    }
}
