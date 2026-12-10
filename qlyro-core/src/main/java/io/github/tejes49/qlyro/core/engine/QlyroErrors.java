package io.github.tejes49.qlyro.core.engine;

import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import io.github.tejes49.qlyro.core.calc.AnalysisLimitExceededException;
import io.github.tejes49.qlyro.core.calc.SlicingViolation;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Builds QLYRO's GraphQL errors (CLAUDE.md §7.3). Each carries {@code extensions.code}. */
public final class QlyroErrors {

    private QlyroErrors() {}

    /**
     * {@code QLYRO_COST_LIMIT_EXCEEDED}: "Operation cost 1602 exceeds the maximum of 1000."
     *
     * @param estimatedCost the requested cost (estimate rounded up)
     * @param maxCost the configured maximum
     * @return the error
     */
    public static GraphQLError costLimitExceeded(long estimatedCost, long maxCost) {
        Map<String, @Nullable Object> extensions = extensions(QlyroErrorType.COST_LIMIT_EXCEEDED);
        extensions.put("estimatedCost", estimatedCost);
        extensions.put("maxCost", maxCost);
        return error(
                QlyroErrorType.COST_LIMIT_EXCEEDED,
                "Operation cost " + estimatedCost + " exceeds the maximum of " + maxCost + ".",
                extensions);
    }

    /**
     * {@code QLYRO_THROTTLED}: "Cost budget exhausted: operation needs 162 points, 100 available.
     * Retry in 2s."
     *
     * @param requestedCost the requested cost
     * @param remaining points left in the client's bucket
     * @param retryAfterSeconds seconds until the bucket could pay
     * @return the error
     */
    public static GraphQLError throttled(long requestedCost, long remaining, long retryAfterSeconds) {
        Map<String, @Nullable Object> extensions = extensions(QlyroErrorType.THROTTLED);
        extensions.put("requestedCost", requestedCost);
        extensions.put("remaining", remaining);
        extensions.put("retryAfterSeconds", retryAfterSeconds);
        return error(
                QlyroErrorType.THROTTLED,
                "Cost budget exhausted: operation needs " + requestedCost + " points, " + remaining
                        + " available. Retry in " + retryAfterSeconds + "s.",
                extensions);
    }

    /**
     * {@code QLYRO_SLICING_ARGUMENT_REQUIRED}: a field needs exactly one of its slicing arguments.
     *
     * @param violation the field, its slicing arguments and those supplied
     * @return the error
     */
    public static GraphQLError slicingArgumentRequired(SlicingViolation violation) {
        Map<String, @Nullable Object> extensions = extensions(QlyroErrorType.SLICING_ARGUMENT_REQUIRED);
        extensions.put("coordinate", violation.coordinate());
        extensions.put("slicingArguments", violation.slicingArguments());
        extensions.put("provided", violation.provided());
        return error(
                QlyroErrorType.SLICING_ARGUMENT_REQUIRED,
                "Field " + violation.coordinate() + " needs exactly one of the slicing arguments "
                        + violation.slicingArguments() + ", got "
                        + (violation.provided().isEmpty()
                                ? "none"
                                : violation.provided().toString()) + ".",
                extensions);
    }

    /**
     * {@code QLYRO_ANALYSIS_LIMIT}: {@code limit} is the configured maximum, {@code value} the value
     * graphql-java reported ({@code null} when it could not be read, D-32), and {@code analysisLimit}
     * names the limit ({@code max-fields} or {@code max-depth}).
     *
     * @param exception the limit exceeded
     * @return the error
     */
    public static GraphQLError analysisLimit(AnalysisLimitExceededException exception) {
        Map<String, @Nullable Object> extensions = extensions(QlyroErrorType.ANALYSIS_LIMIT);
        extensions.put("limit", exception.max());
        extensions.put("value", exception.value());
        extensions.put(
                "analysisLimit",
                exception.limit() == AnalysisLimitExceededException.Limit.MAX_FIELDS ? "max-fields" : "max-depth");
        return error(QlyroErrorType.ANALYSIS_LIMIT, String.valueOf(exception.getMessage()), extensions);
    }

    private static Map<String, @Nullable Object> extensions(QlyroErrorType type) {
        Map<String, @Nullable Object> extensions = new LinkedHashMap<>();
        extensions.put("code", type.code());
        return extensions;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static GraphQLError error(QlyroErrorType type, String message, Map<String, @Nullable Object> extensions) {
        return GraphqlErrorBuilder.newError()
                .errorType(type)
                .message("%s", message)
                .extensions((Map) extensions)
                .build();
    }
}
