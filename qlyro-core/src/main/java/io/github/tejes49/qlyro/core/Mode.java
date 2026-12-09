package io.github.tejes49.qlyro.core;

/**
 * How QLYRO reacts to an operation that is too expensive or cannot be paid for.
 *
 * <p>See CLAUDE.md §7.1.
 */
public enum Mode {
    /**
     * Never rejects and never changes {@code data} or {@code errors}: costs are computed, reported and
     * emitted as "would-reject" / "would-throttle" events only. The default.
     */
    MEASURE,

    /** Rejects over-limit or unaffordable operations before any resolver runs. */
    ENFORCE
}
