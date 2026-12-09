package io.github.tejes49.qlyro.core.calc;

import graphql.execution.AbortExecutionException;
import graphql.execution.CoercedVariables;
import graphql.execution.RawVariables;
import graphql.language.Document;
import graphql.language.FragmentDefinition;
import graphql.language.OperationDefinition;
import graphql.normalized.ExecutableNormalizedOperation;
import graphql.normalized.ExecutableNormalizedOperationFactory;
import graphql.schema.GraphQLSchema;
import io.github.tejes49.qlyro.core.QlyroConfig;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Builds graphql-java's {@code ExecutableNormalizedOperation} with QLYRO's analysis limits (CLAUDE.md
 * §6.7, §6.9): fragments merged, {@code @skip}/{@code @include} applied, variables coerced, abstract
 * types split per object type. Exceeding {@code maxFields} / {@code maxDepth} throws
 * {@link AnalysisLimitExceededException}.
 */
public final class NormalizedOperations {

    /** graphql-java 25/26 messages: "Maximum field count exceeded. 4 > 3", "Maximum query depth exceeded. 3 > 2". */
    private static final Pattern LIMIT_MESSAGE =
            Pattern.compile("Maximum (field count|query depth) exceeded\\. (\\d+) > (\\d+)");

    private NormalizedOperations() {}

    /**
     * Normalizes an operation whose variables are already coerced (the execution path).
     *
     * @param schema the schema
     * @param operation the operation to normalize
     * @param fragments the document's fragments by name
     * @param variables coerced variables
     * @param config supplies {@code maxFields} and {@code maxDepth}
     * @return the normalized operation
     * @throws AnalysisLimitExceededException if an analysis limit is exceeded
     */
    public static ExecutableNormalizedOperation create(
            GraphQLSchema schema,
            OperationDefinition operation,
            Map<String, FragmentDefinition> fragments,
            CoercedVariables variables,
            QlyroConfig config) {
        return limited(
                config,
                options -> ExecutableNormalizedOperationFactory.createExecutableNormalizedOperation(
                        schema, operation, fragments, variables, options));
    }

    /**
     * Normalizes an operation of a parsed document, coercing raw (e.g. JSON) variables first. Used by
     * tests and build-time tooling.
     *
     * @param schema the schema
     * @param document the parsed document
     * @param operationName operation to normalize; {@code null} if the document has only one
     * @param rawVariables variables as received
     * @param config supplies {@code maxFields} and {@code maxDepth}
     * @return the normalized operation
     * @throws AnalysisLimitExceededException if an analysis limit is exceeded
     * @throws graphql.GraphQLException (or a subclass) if the variables cannot be coerced
     */
    public static ExecutableNormalizedOperation create(
            GraphQLSchema schema,
            Document document,
            @Nullable String operationName,
            Map<String, Object> rawVariables,
            QlyroConfig config) {
        return limited(
                config,
                options -> ExecutableNormalizedOperationFactory.createExecutableNormalizedOperationWithRawVariables(
                        schema, document, operationName, RawVariables.of(rawVariables), options));
    }

    static ExecutableNormalizedOperationFactory.Options options(QlyroConfig config) {
        return ExecutableNormalizedOperationFactory.Options.defaultOptions()
                .maxFieldsCount(config.maxFields())
                .maxChildrenDepth(config.maxDepth());
    }

    /**
     * Runs the factory with QLYRO's limits and turns graphql-java's limit abort into
     * {@link AnalysisLimitExceededException}. graphql-java reports the limit only as message text, so
     * reading it must never break analysis (D-32): if the message is not the known one, the exception
     * still carries the configured maximum, with {@code value = null}, and the limit kind comes from
     * the message wording or, failing that, from {@link #exceededLimit}.
     */
    static ExecutableNormalizedOperation limited(
            QlyroConfig config,
            Function<ExecutableNormalizedOperationFactory.Options, ExecutableNormalizedOperation> factory) {
        try {
            return factory.apply(options(config));
        } catch (AbortExecutionException e) {
            String message = String.valueOf(e.getMessage());
            Matcher matcher = LIMIT_MESSAGE.matcher(message);
            AnalysisLimitExceededException.Limit limit;
            @Nullable Integer value = null;
            if (matcher.find()) {
                limit = matcher.group(1).equals("field count")
                        ? AnalysisLimitExceededException.Limit.MAX_FIELDS
                        : AnalysisLimitExceededException.Limit.MAX_DEPTH;
                value = parse(matcher.group(2));
            } else {
                limit = limitNamedIn(message.toLowerCase(Locale.ROOT));
                if (limit == null) {
                    limit = exceededLimit(config, factory);
                }
            }
            throw new AnalysisLimitExceededException(
                    limit,
                    limit == AnalysisLimitExceededException.Limit.MAX_FIELDS ? config.maxFields() : config.maxDepth(),
                    value,
                    e);
        }
    }

    private static AnalysisLimitExceededException.@Nullable Limit limitNamedIn(String message) {
        boolean depth = message.contains("depth");
        boolean fields = message.contains("field");
        if (depth == fields) {
            return null;
        }
        return depth ? AnalysisLimitExceededException.Limit.MAX_DEPTH : AnalysisLimitExceededException.Limit.MAX_FIELDS;
    }

    /**
     * Tells which limit was exceeded when the message names neither: runs the factory again with the
     * depth limit lifted but the field limit kept (so the work stays bounded by {@code maxFields}). If
     * it aborts again the field limit was exceeded; otherwise the depth limit.
     */
    private static AnalysisLimitExceededException.Limit exceededLimit(
            QlyroConfig config,
            Function<ExecutableNormalizedOperationFactory.Options, ExecutableNormalizedOperation> factory) {
        try {
            factory.apply(options(config).maxChildrenDepth(Integer.MAX_VALUE));
            return AnalysisLimitExceededException.Limit.MAX_DEPTH;
        } catch (AbortExecutionException e) {
            return AnalysisLimitExceededException.Limit.MAX_FIELDS;
        } catch (RuntimeException e) {
            return AnalysisLimitExceededException.Limit.MAX_DEPTH;
        }
    }

    private static @Nullable Integer parse(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
