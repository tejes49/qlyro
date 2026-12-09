package io.github.tejes49.qlyro.core.calc;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Per-coordinate detail of a cost calculation, for debugging and calibration.
 *
 * <p>For each field coordinate ({@code Type.field}) that contributed to the result: how many times it
 * is resolved (estimated, or counted in the response) and its inclusive cost, i.e. the field together
 * with everything selected below it, summed over all those resolutions. Inclusive costs of nested
 * coordinates overlap by design. For abstract types only the concrete type that decided the maximum
 * is included.
 *
 * @param entries coordinate → entry, sorted by coordinate
 */
public record CostBreakdown(Map<String, Entry> entries) {

    /**
     * Copies the map so the record is immutable; iteration order is preserved.
     *
     * @param entries coordinate → entry
     */
    public CostBreakdown {
        entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    /**
     * Detail for one coordinate.
     *
     * @param count number of resolutions
     * @param cost inclusive cost of those resolutions
     */
    public record Entry(double count, double cost) {}
}
