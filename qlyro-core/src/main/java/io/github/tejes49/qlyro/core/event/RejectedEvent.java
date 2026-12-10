package io.github.tejes49.qlyro.core.event;

import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * An operation failed one of the checks before execution (analysis limits, slicing rules, maximum
 * cost; §7.2). Budget failures are reported through {@link ThrottledEvent} instead.
 *
 * @param operation the operation
 * @param reason which check failed
 * @param wouldReject {@code true} in measure mode, where the operation runs anyway; {@code false} when
 *     it was rejected
 * @param details the error's {@code extensions} (§7.3), e.g. {@code estimatedCost} and {@code maxCost}
 */
public record RejectedEvent(
        OperationInfo operation, QlyroErrorType reason, boolean wouldReject, Map<String, @Nullable Object> details) {

    /**
     * Copies the details.
     *
     * @param operation the operation
     * @param reason which check failed
     * @param wouldReject whether this is measure mode
     * @param details error extensions
     */
    public RejectedEvent {
        details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }
}
