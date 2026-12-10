package io.github.tejes49.qlyro.core.calc;

import org.jspecify.annotations.Nullable;

/**
 * The operation exceeds one of QLYRO's analysis limits on the normalized operation (CLAUDE.md §6.9),
 * reported as {@code QLYRO_ANALYSIS_LIMIT} (§7.3).
 */
public final class AnalysisLimitExceededException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Which analysis limit was exceeded. */
    public enum Limit {
        /** {@code qlyro.analysis.max-fields}. */
        MAX_FIELDS,

        /** {@code qlyro.analysis.max-depth}. */
        MAX_DEPTH
    }

    /** The limit exceeded. */
    private final Limit limit;

    /** Its configured maximum. */
    private final int max;

    /** The value graphql-java reported, or {@code null} if it could not be read. */
    private final @Nullable Integer value;

    /**
     * Creates the exception.
     *
     * @param limit the limit exceeded
     * @param max its configured maximum
     * @param value the value that exceeded it, as reported by graphql-java (analysis stops at the
     *     first excess, so this is not necessarily the operation's total), or {@code null} if graphql-java's
     *     message could not be read
     * @param cause the graphql-java exception
     */
    public AnalysisLimitExceededException(Limit limit, int max, @Nullable Integer value, Throwable cause) {
        super(describe(limit, max, value), cause);
        this.limit = limit;
        this.max = max;
        this.value = value;
    }

    /**
     * Returns the limit exceeded.
     *
     * @return the limit
     */
    public Limit limit() {
        return limit;
    }

    /**
     * Returns the configured maximum.
     *
     * @return the maximum
     */
    public int max() {
        return max;
    }

    /**
     * Returns the value that exceeded the maximum.
     *
     * @return the value, or {@code null} if unknown
     */
    public @Nullable Integer value() {
        return value;
    }

    private static String describe(Limit limit, int max, @Nullable Integer value) {
        String what = limit == Limit.MAX_FIELDS ? "field count" : "depth";
        return "Operation " + what + (value != null ? " " + value : "") + " exceeds the maximum of " + max + ".";
    }
}
