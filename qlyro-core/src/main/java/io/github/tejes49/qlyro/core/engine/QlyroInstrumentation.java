package io.github.tejes49.qlyro.core.engine;

import graphql.ExecutionResult;
import graphql.GraphQLContext;
import graphql.GraphQLError;
import graphql.execution.AbortExecutionException;
import graphql.execution.ExecutionContext;
import graphql.execution.instrumentation.Instrumentation;
import graphql.execution.instrumentation.InstrumentationContext;
import graphql.execution.instrumentation.InstrumentationState;
import graphql.execution.instrumentation.SimpleInstrumentationContext;
import graphql.execution.instrumentation.parameters.InstrumentationCreateStateParameters;
import graphql.execution.instrumentation.parameters.InstrumentationExecuteOperationParameters;
import graphql.execution.instrumentation.parameters.InstrumentationExecutionParameters;
import graphql.language.OperationDefinition;
import graphql.normalized.ExecutableNormalizedField;
import graphql.normalized.ExecutableNormalizedOperation;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.core.calc.AnalysisLimitExceededException;
import io.github.tejes49.qlyro.core.calc.CostCalculator;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.calc.NormalizedOperations;
import io.github.tejes49.qlyro.core.event.EstimatedEvent;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.core.event.RejectedEvent;
import io.github.tejes49.qlyro.core.event.ThrottledEvent;
import io.github.tejes49.qlyro.core.schema.CostModel;
import io.github.tejes49.qlyro.core.schema.CostModelCache;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;

/**
 * The graphql-java {@link Instrumentation} that prices every operation before any resolver runs
 * (CLAUDE.md §5.1, §7). Works with any graphql-java server:
 *
 * <pre>{@code
 * GraphQL graphQL = GraphQL.newGraphQL(schema)
 *         .instrumentation(new QlyroInstrumentation(config, NoopBudget.INSTANCE, List.of()))
 *         .build();
 * }</pre>
 *
 * <p>In {@code beginExecuteOperation} it builds the normalized operation, estimates its cost and runs
 * the checks of §7.2 in order: analysis limits, slicing rules, maximum cost, budget. In enforce mode a
 * failed check throws {@link AbortExecutionException}, so no resolver runs and nothing is charged for
 * checks 1–3; in measure mode failures are only reported to listeners, and an operation that failed
 * checks 1–3 runs without being charged, exactly as enforce mode would charge nothing for it. In
 * {@code instrumentExecutionResult} it measures the actual cost from the response, refunds the
 * difference, adds {@code extensions.cost} and stores a {@link QlyroReport} in the
 * {@code GraphQLContext}. No per-field hook is used (D-5).
 *
 * <p>The client key is read from the {@code GraphQLContext} entry {@link QlyroContextKeys#CLIENT_KEY}.
 */
public final class QlyroInstrumentation implements Instrumentation {

    private final QlyroConfig config;
    private final CostBudget budget;
    private final Listeners listeners;
    private final CostModelCache models;
    private final @Nullable ListSizeRecorder recorder;

    /**
     * Creates the instrumentation without the calibration advisor.
     *
     * @param config the configuration
     * @param budget the points budget; {@link NoopBudget#INSTANCE} for none
     * @param listeners notified about every operation; may be empty
     */
    public QlyroInstrumentation(QlyroConfig config, CostBudget budget, List<QlyroListener> listeners) {
        this(config, budget, listeners, null, Listeners.LOG_WARNING);
    }

    /**
     * Creates the instrumentation.
     *
     * @param config the configuration
     * @param budget the points budget; {@link NoopBudget#INSTANCE} for none
     * @param listeners notified about every operation; may be empty
     * @param recorder receives observed list sizes and per-coordinate costs of executed operations
     *     (calibration advisor); {@code null} to record nothing and do no extra work
     */
    public QlyroInstrumentation(
            QlyroConfig config, CostBudget budget, List<QlyroListener> listeners, @Nullable ListSizeRecorder recorder) {
        this(config, budget, listeners, recorder, Listeners.LOG_WARNING);
    }

    QlyroInstrumentation(
            QlyroConfig config,
            CostBudget budget,
            List<QlyroListener> listeners,
            @Nullable ListSizeRecorder recorder,
            BiConsumer<QlyroListener, Exception> listenerWarning) {
        this.config = Objects.requireNonNull(config, "config");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.listeners = new Listeners(listeners, listenerWarning);
        this.models = new CostModelCache(config.weights());
        this.recorder = recorder;
    }

    /**
     * Creates the per-request {@link QlyroState}.
     *
     * @param parameters ignored
     * @return a completed future with a new state
     */
    @Override
    public CompletableFuture<@Nullable InstrumentationState> createStateAsync(
            InstrumentationCreateStateParameters parameters) {
        return CompletableFuture.completedFuture(new QlyroState());
    }

    /**
     * Estimates the operation and runs the checks of §7.2.
     *
     * @param parameters gives the execution context
     * @param state the request's {@link QlyroState}
     * @return a no-op context
     * @throws AbortExecutionException in enforce mode, when a check fails
     */
    @Override
    public InstrumentationContext<ExecutionResult> beginExecuteOperation(
            InstrumentationExecuteOperationParameters parameters, @Nullable InstrumentationState state) {
        if (state instanceof QlyroState qlyro) {
            check(qlyro, parameters.getExecutionContext());
        }
        return SimpleInstrumentationContext.noOp();
    }

    /**
     * Measures the actual cost, refunds the difference, reports, and adds {@code extensions.cost}.
     *
     * @param result the execution result (also for rejected operations)
     * @param parameters gives the {@code GraphQLContext}
     * @param state the request's {@link QlyroState}
     * @return the result, with {@code extensions.cost} when enabled
     */
    @Override
    public CompletableFuture<ExecutionResult> instrumentExecutionResult(
            ExecutionResult result,
            InstrumentationExecutionParameters parameters,
            @Nullable InstrumentationState state) {
        if (!(state instanceof QlyroState qlyro) || qlyro.operation == null) {
            return CompletableFuture.completedFuture(result);
        }
        QlyroReport report = complete(qlyro, qlyro.operation, result, parameters.getGraphQLContext());
        if (!config.responseExtensions()) {
            return CompletableFuture.completedFuture(result);
        }
        return CompletableFuture.completedFuture(
                result.transform(builder -> builder.addExtension("cost", report.costExtension())));
    }

    private void check(QlyroState state, ExecutionContext context) {
        OperationDefinition definition = context.getOperationDefinition();
        OperationInfo operation = new OperationInfo(
                definition.getOperation(), definition.getName(), clientKey(context.getGraphQLContext()));
        state.operation = operation;
        CostModel model = models.get(context.getGraphQLSchema());
        state.model = model;

        // 1. analysis limits
        ExecutableNormalizedOperation normalized;
        try {
            normalized = NormalizedOperations.create(
                    context.getGraphQLSchema(),
                    definition,
                    context.getFragmentsByName(),
                    context.getCoercedVariables(),
                    config);
        } catch (AnalysisLimitExceededException e) {
            fail(state, QlyroErrorType.ANALYSIS_LIMIT, List.of(QlyroErrors.analysisLimit(e)));
            return; // measure mode: nothing to price or charge
        }
        state.normalized = normalized;
        // the per-coordinate breakdown only feeds the advisor: computed only when it records
        CostResult estimate = CostCalculator.estimate(normalized, model, config, recorder != null);
        state.estimate = estimate;
        listeners.notify(listener -> listener.onEstimated(new EstimatedEvent(operation, estimate)));

        // 2. slicing rules
        if (!estimate.slicingViolations().isEmpty()) {
            fail(
                    state,
                    QlyroErrorType.SLICING_ARGUMENT_REQUIRED,
                    estimate.slicingViolations().stream()
                            .map(QlyroErrors::slicingArgumentRequired)
                            .toList());
        }

        // 3. maximum cost
        long requested = estimate.points();
        if (requested > config.maxOperationCost()) {
            fail(
                    state,
                    QlyroErrorType.COST_LIMIT_EXCEEDED,
                    List.of(QlyroErrors.costLimitExceeded(requested, config.maxOperationCost())));
        }

        // 4. budget: only operations that enforce mode would let through reach it, so measure mode
        // charges exactly what enforce mode would (D-41)
        if (!state.violations.isEmpty()
                || budget == NoopBudget.INSTANCE
                || (config.skipIntrospection() && introspectionOnly(normalized))) {
            return;
        }
        BudgetDecision decision = budget.tryConsume(operation.clientKey(), requested);
        if (decision.consumed()) {
            // only points really taken from the bucket can be refunded later
            state.pointsTaken = decision.charged() && requested > 0;
            state.charged = state.pointsTaken ? requested : 0;
            return;
        }
        state.violations.add(QlyroErrorType.THROTTLED);
        state.retryAfterSeconds = decision.retryAfterSeconds();
        boolean measure = config.mode() == Mode.MEASURE;
        listeners.notify(listener -> listener.onThrottled(new ThrottledEvent(operation, requested, decision, measure)));
        if (!measure) {
            state.executed = false;
            throw new AbortExecutionException(
                    List.of(QlyroErrors.throttled(requested, decision.remaining(), decision.retryAfterSeconds())));
        }
    }

    /** Records a failed check; in enforce mode rejects the operation. */
    private void fail(QlyroState state, QlyroErrorType type, List<GraphQLError> errors) {
        state.violations.add(type);
        boolean measure = config.mode() == Mode.MEASURE;
        Map<String, Object> details = Objects.requireNonNullElse(errors.get(0).getExtensions(), Map.of());
        OperationInfo operation = Objects.requireNonNull(state.operation);
        listeners.notify(listener -> listener.onRejected(new RejectedEvent(operation, type, measure, details)));
        if (!measure) {
            state.executed = false;
            throw new AbortExecutionException(errors);
        }
    }

    private QlyroReport complete(
            QlyroState state, OperationInfo operation, ExecutionResult result, GraphQLContext context) {
        CostResult actual = null;
        long refunded = 0;
        ExecutableNormalizedOperation normalized = state.normalized;
        CostModel model = state.model;
        if (state.executed
                && normalized != null
                && model != null
                && operation.type() != OperationDefinition.Operation.SUBSCRIPTION) {
            // no data (e.g. a fatal error) prices as the base cost only, so all but the base is refunded (§6.9)
            Object data = result.getData();
            ListSizeRecorder sizes = recorder;
            actual = CostCalculator.actual(normalized, model, config, data, sizes != null, sizes);
            CostResult estimate = state.estimate;
            // an operation without data (fatal error) says nothing about list sizes or field costs
            if (sizes != null
                    && data instanceof Map<?, ?>
                    && estimate != null
                    && estimate.breakdown() != null
                    && actual.breakdown() != null) {
                sizes.recordCosts(estimate.breakdown(), actual.breakdown());
            }
            long refund = state.charged - actual.points();
            if (state.pointsTaken && refund > 0) {
                budget.refund(operation.clientKey(), refund);
                refunded = refund;
            }
        }
        BudgetSnapshot snapshot = budget.snapshot(operation.clientKey()).orElse(null);
        QlyroReport report = new QlyroReport(
                operation,
                config.mode(),
                config.costModel(),
                config.maxOperationCost(),
                state.estimate,
                actual,
                state.violations,
                state.executed,
                state.charged,
                refunded,
                snapshot,
                state.retryAfterSeconds);
        context.put(QlyroContextKeys.REPORT, report);
        listeners.notify(listener -> listener.onCompleted(report));
        return report;
    }

    private static String clientKey(GraphQLContext context) {
        Object key = context.get(QlyroContextKeys.CLIENT_KEY);
        return key instanceof String text && !text.isBlank() ? text : QlyroContextKeys.ANONYMOUS_CLIENT_KEY;
    }

    /** Every root field is an introspection field ({@code __schema}, {@code __type}, {@code __typename}). */
    private static boolean introspectionOnly(ExecutableNormalizedOperation normalized) {
        List<ExecutableNormalizedField> roots = normalized.getTopLevelFields();
        return !roots.isEmpty()
                && roots.stream().allMatch(field -> field.getName().startsWith("__"));
    }
}
