package io.github.tejes49.qlyro.core.event;

import io.github.tejes49.qlyro.core.engine.QlyroReport;

/**
 * SPI: notified about each operation QLYRO prices (§5.4). All methods do nothing by default.
 *
 * <p>Methods are called on the request thread, so they should be quick. An exception thrown by a
 * listener is caught and logged (once per listener class at WARN); it never affects the request.
 */
public interface QlyroListener {

    /**
     * The operation was priced. Not called when an analysis limit stopped the estimate.
     *
     * @param event the operation and its estimate
     */
    default void onEstimated(EstimatedEvent event) {}

    /**
     * The operation failed a check (or would have, in measure mode).
     *
     * @param event the operation, the check and whether it was only reported
     */
    default void onRejected(RejectedEvent event) {}

    /**
     * The client's budget could not pay the operation (or could not, in measure mode).
     *
     * @param event the operation, its requested cost and the budget's answer
     */
    default void onThrottled(ThrottledEvent event) {}

    /**
     * The operation finished, executed or rejected.
     *
     * @param report everything QLYRO knows about the operation
     */
    default void onCompleted(QlyroReport report) {}
}
