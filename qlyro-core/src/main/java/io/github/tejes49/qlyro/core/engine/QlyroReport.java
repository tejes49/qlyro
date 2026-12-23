package io.github.tejes49.qlyro.core.engine;

import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What QLYRO did with one operation. Stored in the {@code GraphQLContext} under
 * {@link QlyroContextKeys#REPORT} and passed to {@code QlyroListener.onCompleted}.
 *
 * @param operation the operation
 * @param mode the mode it ran under
 * @param costModel the cost model used
 * @param maxCost the configured maximum operation cost
 * @param estimate the estimated cost, or {@code null} when an analysis limit stopped the estimate
 * @param actual the actual cost, or {@code null} for rejected operations, subscriptions and operations
 *     that were never estimated
 * @param violations the checks that failed, in check order (§7.2); in enforce mode at most one, the one
 *     that rejected the operation
 * @param executed whether the operation ran ({@code false} when it was rejected)
 * @param charged points consumed from the client's budget
 * @param refunded points returned to the client's budget after execution
 * @param budget the client's bucket after the refund, or {@code null} without a budget
 * @param retryAfterSeconds when the budget could not pay ({@link QlyroErrorType#THROTTLED}, also as a
 *     would-throttle in measure mode), seconds until it could; 0 otherwise
 */
public record QlyroReport(
        OperationInfo operation,
        Mode mode,
        CostModelKind costModel,
        long maxCost,
        @Nullable CostResult estimate,
        @Nullable CostResult actual,
        List<QlyroErrorType> violations,
        boolean executed,
        long charged,
        long refunded,
        @Nullable BudgetSnapshot budget,
        long retryAfterSeconds) {

    /**
     * Copies the violations.
     *
     * @param operation operation
     * @param mode mode
     * @param costModel cost model
     * @param maxCost maximum cost
     * @param estimate estimate, nullable
     * @param actual actual cost, nullable
     * @param violations failed checks
     * @param executed whether it ran
     * @param charged points charged
     * @param refunded points refunded
     * @param budget bucket state, nullable
     * @param retryAfterSeconds seconds until the budget could pay, 0 unless throttled
     */
    public QlyroReport {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(costModel, "costModel");
        violations = List.copyOf(violations);
        if (retryAfterSeconds < 0) {
            throw new IllegalArgumentException("retryAfterSeconds must be at least 0, got " + retryAfterSeconds);
        }
    }

    /**
     * Returns the requested cost: the estimate rounded up (§6.9), or 0 without an estimate.
     *
     * @return requested points
     */
    public long requested() {
        return estimate == null ? 0 : estimate.points();
    }

    /**
     * Returns whether the client's budget could not pay for the operation: it was rejected with
     * {@code QLYRO_THROTTLED} (enforce mode) or ran as a would-throttle (measure mode).
     *
     * @return {@code true} if throttled or would-throttle
     */
    public boolean throttled() {
        return violations.contains(QlyroErrorType.THROTTLED);
    }

    /**
     * Returns whether the operation was rejected (enforce mode) and did not run.
     *
     * @return {@code true} if rejected
     */
    public boolean rejected() {
        return !executed;
    }

    /**
     * Returns the {@code extensions.cost} block (§7.4): {@code model}, {@code mode}, {@code estimated}
     * (when estimated), {@code actual} (when measured), {@code max}, and {@code budget} (with a budget).
     *
     * @return an unmodifiable, ordered map
     */
    public Map<String, Object> costExtension() {
        Map<String, Object> cost = new LinkedHashMap<>();
        cost.put("model", costModel.name().toLowerCase(Locale.ROOT));
        cost.put("mode", mode.name().toLowerCase(Locale.ROOT));
        if (estimate != null) {
            cost.put("estimated", estimate.points());
        }
        if (actual != null) {
            cost.put("actual", actual.points());
        }
        cost.put("max", maxCost);
        if (budget != null) {
            Map<String, Object> bucket = new LinkedHashMap<>();
            bucket.put("capacity", budget.capacity());
            bucket.put("remaining", budget.remaining());
            bucket.put("restoreRate", budget.restoreRate());
            cost.put("budget", Collections.unmodifiableMap(bucket));
        }
        return Collections.unmodifiableMap(cost);
    }
}
