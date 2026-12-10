package io.github.tejes49.qlyro.core.event;

import io.github.tejes49.qlyro.core.calc.CostResult;

/**
 * An operation was priced, before any check ran (§7.2).
 *
 * @param operation the operation
 * @param estimate the estimated cost
 */
public record EstimatedEvent(OperationInfo operation, CostResult estimate) {

    /**
     * Returns the requested cost: the estimate rounded up to whole points (§6.9).
     *
     * @return requested points
     */
    public long requested() {
        return estimate.points();
    }
}
