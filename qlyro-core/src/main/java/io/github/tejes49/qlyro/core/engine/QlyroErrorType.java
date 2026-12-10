package io.github.tejes49.qlyro.core.engine;

import graphql.ErrorClassification;
import graphql.GraphQLError;

/**
 * Classification of QLYRO's errors (CLAUDE.md §7.3). In the response, {@code classification} and
 * {@code extensions.code} hold the {@link #code()}.
 */
public enum QlyroErrorType implements ErrorClassification {

    /** The normalized operation exceeds {@code qlyro.analysis.max-fields} or {@code max-depth}. */
    ANALYSIS_LIMIT("QLYRO_ANALYSIS_LIMIT"),

    /** A field with {@code requireOneSlicingArgument} did not get exactly one slicing argument. */
    SLICING_ARGUMENT_REQUIRED("QLYRO_SLICING_ARGUMENT_REQUIRED"),

    /** The estimated cost exceeds {@code qlyro.max-operation-cost}. */
    COST_LIMIT_EXCEEDED("QLYRO_COST_LIMIT_EXCEEDED"),

    /** The client's budget cannot pay the requested cost. */
    THROTTLED("QLYRO_THROTTLED");

    private final String code;

    QlyroErrorType(String code) {
        this.code = code;
    }

    /**
     * Returns the error code, e.g. {@code QLYRO_COST_LIMIT_EXCEEDED}.
     *
     * @return the code
     */
    public String code() {
        return code;
    }

    /**
     * Returns the {@link #code()} as the error's {@code classification}.
     *
     * @param error the error being serialised
     * @return the code
     */
    @Override
    public Object toSpecification(GraphQLError error) {
        return code;
    }
}
