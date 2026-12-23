package io.github.tejes49.qlyro.core.engine;

import graphql.execution.instrumentation.InstrumentationState;
import graphql.normalized.ExecutableNormalizedOperation;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import io.github.tejes49.qlyro.core.schema.CostModel;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Per-request state of {@link QlyroInstrumentation}: what was estimated and charged before execution,
 * read again after it. Created by graphql-java for each execution; not shared between requests.
 */
public final class QlyroState implements InstrumentationState {

    @Nullable
    OperationInfo operation;

    @Nullable
    CostModel model;

    @Nullable
    ExecutableNormalizedOperation normalized;

    @Nullable
    CostResult estimate;

    final List<QlyroErrorType> violations = new ArrayList<>();
    boolean executed = true;
    long charged;
    /** Whether {@code tryConsume} really took {@link #charged} points; only then is a refund made. */
    boolean pointsTaken;

    long retryAfterSeconds;

    QlyroState() {}
}
