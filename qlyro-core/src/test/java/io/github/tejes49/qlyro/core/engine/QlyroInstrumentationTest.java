package io.github.tejes49.qlyro.core.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

import graphql.GraphQLError;
import graphql.execution.instrumentation.Instrumentation;
import graphql.language.OperationDefinition;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import io.github.tejes49.qlyro.core.advisor.Log2Histogram;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.core.engine.Bookstore.Run;
import io.github.tejes49.qlyro.core.event.EstimatedEvent;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.core.event.RejectedEvent;
import io.github.tejes49.qlyro.core.event.ThrottledEvent;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Publisher;

class QlyroInstrumentationTest {

    private static final QlyroConfig ENFORCE =
            QlyroConfig.builder().mode(Mode.ENFORCE).build();
    private static final QlyroConfig MEASURE =
            QlyroConfig.builder().mode(Mode.MEASURE).build();

    private final Bookstore bookstore = new Bookstore();
    private final RecordingListener listener = new RecordingListener();

    private Instrumentation qlyro(QlyroConfig config, CostBudget budget) {
        return new QlyroInstrumentation(config, budget, List.of(listener));
    }

    private static GraphQLError onlyError(Run run) {
        assertThat(run.result().getErrors()).hasSize(1);
        return run.result().getErrors().get(0);
    }

    private static Map<String, Object> extensionsOf(GraphQLError error) {
        return Objects.requireNonNull(error.getExtensions());
    }

    private static QlyroReport report(Run run) {
        return Objects.requireNonNull(run.report(), "no QlyroReport in the GraphQLContext");
    }

    @Nested
    class Pricing {

        @Test
        void homeIsEstimatedAt162AndMeasuredAt42() {
            Run run = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), Bookstore.HOME);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(run.cost())
                    .containsExactly(
                            Map.entry("model", "federation"),
                            Map.entry("mode", "enforce"),
                            Map.entry("estimated", 162L),
                            Map.entry("actual", 42L),
                            Map.entry("max", 1000L));
            QlyroReport report = report(run);
            assertThat(report.operation())
                    .isEqualTo(new OperationInfo(OperationDefinition.Operation.QUERY, "Home", "anonymous"));
            assertThat(report.requested()).isEqualTo(162);
            assertThat(Objects.requireNonNull(report.actual()).points()).isEqualTo(42);
            assertThat(report.executed()).isTrue();
            assertThat(report.violations()).isEmpty();
            assertThat(report.charged()).isZero();
            assertThat(report.budget()).isNull();
        }

        @Test
        void listenersHearTheEstimateAndTheCompletion() {
            Run run = bookstore.execute(qlyro(MEASURE, NoopBudget.INSTANCE), Bookstore.HOME);

            assertThat(listener.events).hasSize(2);
            assertThat(listener.of(EstimatedEvent.class))
                    .singleElement()
                    .satisfies(event -> assertThat(event.requested()).isEqualTo(162));
            assertThat(listener.of(QlyroReport.class)).containsExactly(report(run));
        }

        @Test
        void ibmModelIsReported() {
            QlyroConfig ibm = ENFORCE.toBuilder().costModel(CostModelKind.IBM).build();

            Run run = bookstore.execute(qlyro(ibm, NoopBudget.INSTANCE), Bookstore.HOME);

            assertThat(run.cost()).containsEntry("model", "ibm");
        }

        @Test
        void extensionsCanBeHidden() {
            QlyroConfig hidden = ENFORCE.toBuilder().responseExtensions(false).build();

            Run run = bookstore.execute(qlyro(hidden, NoopBudget.INSTANCE), Bookstore.HOME);

            assertThat(run.cost()).isNull();
            assertThat(run.result().getErrors()).isEmpty();
            assertThat(report(run).requested()).isEqualTo(162);
        }

        @Test
        void operationsThatFailValidationAreNotReported() {
            Run run = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), "{ nope }");

            assertThat(run.result().getErrors()).isNotEmpty();
            assertThat(run.cost()).isNull();
            assertThat(run.report()).isNull();
            assertThat(listener.events).isEmpty();
        }
    }

    @Nested
    class MaximumCost {

        @Test
        void enforceRejectsWithoutRunningAnyResolver() {
            Run run = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), Bookstore.HOME_100);

            GraphQLError error = onlyError(run);
            assertThat(error.getMessage()).isEqualTo("Operation cost 1602 exceeds the maximum of 1000.");
            assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.COST_LIMIT_EXCEEDED);
            assertThat(extensionsOf(error))
                    .containsEntry("code", "QLYRO_COST_LIMIT_EXCEEDED")
                    .containsEntry("estimatedCost", 1602L)
                    .containsEntry("maxCost", 1000L);
            assertThat(run.result().toSpecification())
                    .extractingByKey("errors")
                    .asInstanceOf(LIST)
                    .singleElement(MAP)
                    .containsEntry(
                            "extensions",
                            Map.of(
                                    "code",
                                    "QLYRO_COST_LIMIT_EXCEEDED",
                                    "estimatedCost",
                                    1602L,
                                    "maxCost",
                                    1000L,
                                    "classification",
                                    "QLYRO_COST_LIMIT_EXCEEDED"));
            assertThat(run.result().<Object>getData()).isNull();
            assertThat(bookstore.resolverCalls).hasValue(0);
            assertThat(run.cost()).containsEntry("estimated", 1602L).doesNotContainKey("actual");
            assertThat(listener.of(RejectedEvent.class)).singleElement().satisfies(event -> {
                assertThat(event.reason()).isEqualTo(QlyroErrorType.COST_LIMIT_EXCEEDED);
                assertThat(event.wouldReject()).isFalse();
                assertThat(event.details()).containsEntry("estimatedCost", 1602L);
            });
        }

        @Test
        void rejectedOperationStillProducesAReport() {
            Run run = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), Bookstore.HOME_100);

            QlyroReport report = report(run);
            assertThat(report.rejected()).isTrue();
            assertThat(report.executed()).isFalse();
            assertThat(report.violations()).containsExactly(QlyroErrorType.COST_LIMIT_EXCEEDED);
            assertThat(report.requested()).isEqualTo(1602);
            assertThat(report.actual()).isNull();
            assertThat(listener.of(QlyroReport.class)).containsExactly(report);
        }

        @Test
        void measureRunsTheOperationAndReportsAWouldReject() {
            Run run = bookstore.execute(qlyro(MEASURE, NoopBudget.INSTANCE), Bookstore.HOME_100);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(run.result().<Object>getData()).isNotNull();
            assertThat(bookstore.resolverCalls.get()).isPositive();
            assertThat(listener.of(RejectedEvent.class)).singleElement().satisfies(event -> {
                assertThat(event.reason()).isEqualTo(QlyroErrorType.COST_LIMIT_EXCEEDED);
                assertThat(event.wouldReject()).isTrue();
            });
            QlyroReport report = report(run);
            assertThat(report.executed()).isTrue();
            assertThat(report.violations()).containsExactly(QlyroErrorType.COST_LIMIT_EXCEEDED);
            assertThat(run.cost()).containsEntry("estimated", 1602L).containsEntry("actual", 42L);
        }
    }

    @Nested
    class SlicingRules {

        private static final String BOTH = "{ search(first: 2, last: 2) { name } }";

        @Test
        void enforceRejectsAFieldWithTwoSlicingArguments() {
            Run run = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), BOTH);

            GraphQLError error = onlyError(run);
            assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.SLICING_ARGUMENT_REQUIRED);
            assertThat(error.getMessage())
                    .isEqualTo("Field Query.search needs exactly one of the slicing arguments [first, last], "
                            + "got [first, last].");
            assertThat(extensionsOf(error))
                    .containsEntry("code", "QLYRO_SLICING_ARGUMENT_REQUIRED")
                    .containsEntry("coordinate", "Query.search")
                    .containsEntry("slicingArguments", List.of("first", "last"))
                    .containsEntry("provided", List.of("first", "last"));
            assertThat(bookstore.resolverCalls).hasValue(0);
            assertThat(report(run).violations()).containsExactly(QlyroErrorType.SLICING_ARGUMENT_REQUIRED);
        }

        @Test
        void enforceRejectsAFieldWithoutSlicingArguments() {
            Run run = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), "{ search { name } }");

            assertThat(onlyError(run).getMessage()).endsWith("got none.");
            assertThat(bookstore.resolverCalls).hasValue(0);
        }

        @Test
        void measureRunsTheOperationAndReportsAWouldReject() {
            Run run = bookstore.execute(qlyro(MEASURE, NoopBudget.INSTANCE), BOTH);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(bookstore.resolverCalls.get()).isPositive();
            assertThat(listener.of(RejectedEvent.class)).singleElement().satisfies(event -> {
                assertThat(event.reason()).isEqualTo(QlyroErrorType.SLICING_ARGUMENT_REQUIRED);
                assertThat(event.wouldReject()).isTrue();
            });
        }

        @Test
        void slicingIsCheckedBeforeTheMaximumCost() {
            QlyroConfig tight = ENFORCE.toBuilder().maxOperationCost(1).build();

            Run run = bookstore.execute(qlyro(tight, NoopBudget.INSTANCE), BOTH);

            assertThat(onlyError(run).getErrorType()).isEqualTo(QlyroErrorType.SLICING_ARGUMENT_REQUIRED);
        }
    }

    @Nested
    class AnalysisLimits {

        private final QlyroConfig shallow = QlyroConfig.builder().maxDepth(2).build();

        @Test
        void enforceRejectsAnOperationThatIsTooDeep() {
            Run run = bookstore.execute(
                    qlyro(shallow.toBuilder().mode(Mode.ENFORCE).build(), NoopBudget.INSTANCE), Bookstore.HOME);

            GraphQLError error = onlyError(run);
            assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.ANALYSIS_LIMIT);
            assertThat(extensionsOf(error))
                    .containsEntry("code", "QLYRO_ANALYSIS_LIMIT")
                    .containsEntry("limit", 2)
                    .containsEntry("analysisLimit", "max-depth")
                    .containsKey("value");
            assertThat(bookstore.resolverCalls).hasValue(0);
            assertThat(listener.of(EstimatedEvent.class)).isEmpty();
            QlyroReport report = report(run);
            assertThat(report.estimate()).isNull();
            assertThat(report.requested()).isZero();
            assertThat(run.cost()).doesNotContainKeys("estimated", "actual").containsEntry("max", 1000L);
        }

        @Test
        void enforceRejectsAnOperationWithTooManyFields() {
            QlyroConfig narrow = ENFORCE.toBuilder().maxFields(3).build();

            Run run = bookstore.execute(qlyro(narrow, NoopBudget.INSTANCE), Bookstore.HOME);

            assertThat(extensionsOf(onlyError(run)))
                    .containsEntry("limit", 3)
                    .containsEntry("analysisLimit", "max-fields");
            assertThat(bookstore.resolverCalls).hasValue(0);
        }

        @Test
        void measureRunsTheOperationUnpriced() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(qlyro(shallow, budget), Bookstore.HOME);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(bookstore.resolverCalls.get()).isPositive();
            assertThat(listener.of(RejectedEvent.class)).singleElement().satisfies(event -> {
                assertThat(event.reason()).isEqualTo(QlyroErrorType.ANALYSIS_LIMIT);
                assertThat(event.wouldReject()).isTrue();
            });
            assertThat(budget.calls).isEmpty();
            assertThat(report(run).actual()).isNull();
        }
    }

    @Nested
    class Budgets {

        @Test
        void homeConsumes162AndRefunds120() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(
                    qlyro(ENFORCE, budget), Bookstore.HOME, Map.of(QlyroContextKeys.CLIENT_KEY, "client-1"));

            assertThat(budget.calls).containsExactly("consume client-1 162", "refund client-1 120");
            assertThat(budget.remaining).isEqualTo(958);
            QlyroReport report = report(run);
            assertThat(report.charged()).isEqualTo(162);
            assertThat(report.refunded()).isEqualTo(120);
            assertThat(report.budget()).isEqualTo(new BudgetSnapshot(1000, 958, 50));
            assertThat(report.throttled()).isFalse();
            assertThat(report.retryAfterSeconds()).isZero();
            assertThat(run.cost())
                    .extractingByKey("budget", MAP)
                    .containsExactly(
                            Map.entry("capacity", 1000L), Map.entry("remaining", 958L), Map.entry("restoreRate", 50L));
        }

        @Test
        void enforceThrottlesWhenTheBucketCannotPay() {
            FakeBudget budget = new FakeBudget(1000, 50, 100);

            Run run = bookstore.execute(qlyro(ENFORCE, budget), Bookstore.HOME);

            GraphQLError error = onlyError(run);
            assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.THROTTLED);
            assertThat(error.getMessage())
                    .isEqualTo("Cost budget exhausted: operation needs 162 points, 100 available. Retry in 2s.");
            assertThat(extensionsOf(error))
                    .containsEntry("code", "QLYRO_THROTTLED")
                    .containsEntry("requestedCost", 162L)
                    .containsEntry("remaining", 100L)
                    .containsEntry("retryAfterSeconds", 2L);
            assertThat(bookstore.resolverCalls).hasValue(0);
            assertThat(budget.calls).containsExactly("consume anonymous 162");
            assertThat(budget.remaining).isEqualTo(100);
            assertThat(listener.of(ThrottledEvent.class)).singleElement().satisfies(event -> {
                assertThat(event.requested()).isEqualTo(162);
                assertThat(event.decision()).isEqualTo(BudgetDecision.rejected(100, 2));
                assertThat(event.wouldThrottle()).isFalse();
            });
            QlyroReport report = report(run);
            assertThat(report.violations()).containsExactly(QlyroErrorType.THROTTLED);
            assertThat(report.throttled()).isTrue();
            assertThat(report.retryAfterSeconds()).isEqualTo(2);
            assertThat(report.charged()).isZero();
            assertThat(run.cost()).containsEntry("estimated", 162L).doesNotContainKey("actual");
        }

        @Test
        void measureRunsWithAnEmptyBucketAndConsumesNothing() {
            FakeBudget budget = new FakeBudget(1000, 50, 0);

            Run run = bookstore.execute(qlyro(MEASURE, budget), Bookstore.HOME);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(run.result().<Object>getData()).isNotNull();
            assertThat(budget.calls).containsExactly("consume anonymous 162");
            assertThat(budget.remaining).isZero();
            assertThat(listener.of(ThrottledEvent.class))
                    .singleElement()
                    .satisfies(event -> assertThat(event.wouldThrottle()).isTrue());
            QlyroReport report = report(run);
            assertThat(report.violations()).containsExactly(QlyroErrorType.THROTTLED);
            assertThat(report.throttled()).isTrue();
            assertThat(report.retryAfterSeconds()).isPositive();
            assertThat(report.charged()).isZero();
            assertThat(report.refunded()).isZero();
            assertThat(run.cost()).containsEntry("actual", 42L);
        }

        @Test
        void rejectionsBeforeTheBudgetConsumeNothing() {
            FakeBudget budget = new FakeBudget(10_000, 50, 10_000);

            bookstore.execute(qlyro(ENFORCE, budget), Bookstore.HOME_100);
            bookstore.execute(qlyro(ENFORCE, budget), "{ search(first: 1, last: 1) { name } }");
            bookstore.execute(qlyro(ENFORCE.toBuilder().maxDepth(2).build(), budget), Bookstore.HOME);

            assertThat(budget.calls).isEmpty();
        }

        @Test
        void measureDoesNotChargeAnOperationOverTheMaximum() {
            FakeBudget budget = new FakeBudget(10_000, 50, 10_000);

            Run run = bookstore.execute(qlyro(MEASURE, budget), Bookstore.HOME_100);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(run.result().<Object>getData()).isNotNull();
            assertThat(budget.calls).isEmpty();
            assertThat(budget.remaining).isEqualTo(10_000);
            assertThat(listener.of(RejectedEvent.class))
                    .singleElement()
                    .satisfies(event -> assertThat(event.wouldReject()).isTrue());
            assertThat(listener.of(ThrottledEvent.class)).isEmpty();
            QlyroReport report = report(run);
            assertThat(report.violations()).containsExactly(QlyroErrorType.COST_LIMIT_EXCEEDED);
            assertThat(report.charged()).isZero();
            assertThat(report.refunded()).isZero();
            assertThat(run.cost())
                    .containsEntry("estimated", 1602L)
                    .containsEntry("actual", 42L)
                    .containsKey("budget");
        }

        @Test
        void measureDoesNotChargeAnOperationWithASlicingViolation() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(qlyro(MEASURE, budget), "{ search(first: 1, last: 1) { name } }");

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(budget.calls).isEmpty();
            assertThat(report(run).charged()).isZero();
        }

        @Test
        void unchargedOperationsAreNeverRefunded() {
            FakeBudget budget = new FakeBudget(1000, 50, 900);
            budget.uncharged = true;

            Run home = bookstore.execute(qlyro(ENFORCE, budget), Bookstore.HOME);
            Run measured = bookstore.execute(qlyro(MEASURE, budget), Bookstore.HOME);

            assertThat(home.result().getErrors()).isEmpty();
            assertThat(measured.result().getErrors()).isEmpty();
            assertThat(budget.calls).containsExactly("consume anonymous 162", "consume anonymous 162");
            assertThat(budget.remaining).isEqualTo(900);
            for (Run run : List.of(home, measured)) {
                QlyroReport report = report(run);
                assertThat(report.charged()).isZero();
                assertThat(report.refunded()).isZero();
                assertThat(report.actual()).isNotNull();
            }
        }

        @Test
        void unchargedOperationWithoutDataIsNotRefunded() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);
            budget.uncharged = true;
            QlyroConfig based = ENFORCE.toBuilder().baseCostQuery(5).build();

            Run run = bookstore.execute(qlyro(based, budget), Bookstore.HOME, Map.of(Bookstore.FAIL_PRODUCTS, true));

            assertThat(run.result().<Object>getData()).isNull();

            assertThat(budget.calls).containsExactly("consume anonymous 167");
            assertThat(report(run).refunded()).isZero();
        }

        @Test
        void measureChargesAndRefundsAnAllowedOperation() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(qlyro(MEASURE, budget), Bookstore.HOME);

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(budget.calls).containsExactly("consume anonymous 162", "refund anonymous 120");
            assertThat(budget.remaining).isEqualTo(958);
            QlyroReport report = report(run);
            assertThat(report.violations()).isEmpty();
            assertThat(report.charged()).isEqualTo(162);
            assertThat(report.refunded()).isEqualTo(120);
        }

        @Test
        void operationWithoutDataRefundsAllButTheBaseCost() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);
            QlyroConfig based = ENFORCE.toBuilder().baseCostQuery(5).build();

            Run run = bookstore.execute(qlyro(based, budget), Bookstore.HOME, Map.of(Bookstore.FAIL_PRODUCTS, true));

            assertThat(run.result().<Object>getData()).isNull();
            assertThat(budget.calls).containsExactly("consume anonymous 167", "refund anonymous 162");
            assertThat(report(run).refunded()).isEqualTo(162);
            assertThat(run.cost()).containsEntry("actual", 5L);
        }

        @Test
        void blankClientKeyFallsBackToAnonymous() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            bookstore.execute(qlyro(ENFORCE, budget), Bookstore.HOME, Map.of(QlyroContextKeys.CLIENT_KEY, " "));
            bookstore.execute(qlyro(ENFORCE, budget), Bookstore.HOME, Map.of(QlyroContextKeys.CLIENT_KEY, 42));

            assertThat(budget.calls).allMatch(call -> call.contains(" anonymous "));
        }

        @Test
        void introspectionIsFreeAndSkipsTheBudget() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run schema = bookstore.execute(qlyro(ENFORCE, budget), "{ __schema { queryType { name } } }");
            Run typename = bookstore.execute(qlyro(ENFORCE, budget), "{ __typename }");

            assertThat(schema.result().getErrors()).isEmpty();
            assertThat(schema.cost()).containsEntry("estimated", 0L).containsEntry("actual", 0L);
            assertThat(typename.cost()).containsEntry("estimated", 0L);
            assertThat(budget.calls).isEmpty();
            assertThat(report(schema).charged()).isZero();
        }

        @Test
        void introspectionIsChargedWhenNotSkipped() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);
            QlyroConfig charged = ENFORCE.toBuilder()
                    .skipIntrospection(false)
                    .baseCostQuery(1)
                    .build();

            bookstore.execute(qlyro(charged, budget), "{ __schema { queryType { name } } }");

            assertThat(budget.calls).containsExactly("consume anonymous 1");
        }
    }

    @Nested
    class OperationTypes {

        @Test
        void mutationPaysTheBaseCostWhichIsNeverRefunded() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(
                    qlyro(ENFORCE, budget), "mutation { addReview(productId: \"1\", rating: 5) { rating } }");

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(run.cost()).containsEntry("estimated", 11L).containsEntry("actual", 11L);
            assertThat(budget.calls).containsExactly("consume anonymous 11");
            assertThat(report(run).operation().type()).isEqualTo(OperationDefinition.Operation.MUTATION);
        }

        @Test
        void mutationReturningNullRefundsOnlyItsSelection() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(
                    qlyro(ENFORCE, budget), "mutation { addReview(productId: \"1\", rating: 0) { rating } }");

            assertThat(run.cost()).containsEntry("estimated", 11L).containsEntry("actual", 10L);
            assertThat(budget.calls).containsExactly("consume anonymous 11", "refund anonymous 1");
        }

        @Test
        void subscriptionIsChargedOnceWithoutActualCostOrRefund() {
            FakeBudget budget = new FakeBudget(1000, 50, 1000);

            Run run = bookstore.execute(qlyro(ENFORCE, budget), "subscription { productAdded { name } }");

            assertThat(run.result().getErrors()).isEmpty();
            assertThat(run.result().<Object>getData()).isInstanceOf(Publisher.class);
            assertThat(run.cost()).containsEntry("estimated", 1L).doesNotContainKey("actual");
            assertThat(budget.calls).containsExactly("consume anonymous 1");
            QlyroReport report = report(run);
            assertThat(report.operation().type()).isEqualTo(OperationDefinition.Operation.SUBSCRIPTION);
            assertThat(report.actual()).isNull();
            assertThat(report.refunded()).isZero();
        }
    }

    @Nested
    class Advisor {

        private final ListSizeRecorder recorder = new ListSizeRecorder();

        private Instrumentation advised(QlyroConfig config) {
            return new QlyroInstrumentation(config, NoopBudget.INSTANCE, List.of(), recorder);
        }

        @Test
        void recordsListSizesAndCostsOfAnExecutedOperation() {
            bookstore.execute(advised(ENFORCE), Bookstore.HOME);

            assertThat(recorder.sizes()).containsOnlyKeys("Query.products", "Product.reviews");
            ListSizeRecorder.Sizes products = recorder.sizes().get("Query.products");
            assertThat(products.slicedSamples()).isEqualTo(1);
            assertThat(products.requestedTotal()).isEqualTo(10);
            assertThat(products.returnedTotal()).isEqualTo(4);
            ListSizeRecorder.Sizes reviews = recorder.sizes().get("Product.reviews");
            assertThat(reviews.slicedSamples()).isEqualTo(4);
            assertThat(reviews.requestedTotal()).isEqualTo(20);
            assertThat(reviews.returnedTotal()).isEqualTo(8);
            assertThat(recorder.operations()).isEqualTo(1);
            ListSizeRecorder.CostDelta root = recorder.costs().get("Query.products");
            assertThat(root.estimated()).isEqualTo(162);
            assertThat(root.actual()).isEqualTo(42);
        }

        @Test
        void recordsAssumedSizes() {
            bookstore.execute(advised(ENFORCE), "{ featured { name } }");
            bookstore.execute(advised(ENFORCE), "{ featured { name } }");

            Log2Histogram featured = recorder.sizes().get("Query.featured").assumed();
            assertThat(featured.count()).isEqualTo(2);
            assertThat(featured.max()).isEqualTo(4);
        }

        @Test
        void recordsNothingForARejectedOperation() {
            Run run = bookstore.execute(advised(ENFORCE), Bookstore.HOME_100);

            assertThat(report(run).rejected()).isTrue();
            assertThat(recorder.sizes()).isEmpty();
            assertThat(recorder.operations()).isZero();
        }

        @Test
        void recordsAnOperationMeasureModeLetsThrough() {
            bookstore.execute(advised(MEASURE), Bookstore.HOME_100);

            assertThat(recorder.sizes().get("Query.products").requestedTotal()).isEqualTo(100);
            assertThat(recorder.operations()).isEqualTo(1);
        }

        @Test
        void recordsNothingForSubscriptionsOrOperationsWithoutData() {
            bookstore.execute(advised(ENFORCE), "subscription { productAdded { name } }");
            bookstore.execute(advised(ENFORCE), Bookstore.HOME, Map.of(Bookstore.FAIL_PRODUCTS, true));

            assertThat(recorder.sizes()).isEmpty();
            assertThat(recorder.operations()).isZero();
        }

        @Test
        void withoutARecorderNoBreakdownIsComputed() {
            Run plain = bookstore.execute(qlyro(ENFORCE, NoopBudget.INSTANCE), Bookstore.HOME);
            Run advisedRun = bookstore.execute(advised(ENFORCE), Bookstore.HOME);

            assertThat(report(plain).estimate().breakdown()).isNull();
            assertThat(report(plain).actual().breakdown()).isNull();
            assertThat(report(advisedRun).estimate().breakdown()).isNotNull();
            assertThat(run(advisedRun)).isEqualTo(run(plain)); // same response and extensions
        }

        private Object run(Run run) {
            return run.result().toSpecification();
        }
    }

    @Nested
    class Listeners {

        @Test
        void throwingListenerDoesNotBreakTheRequestAndIsLoggedOnce() {
            QlyroListener broken = new QlyroListener() {
                @Override
                public void onEstimated(EstimatedEvent event) {
                    throw new IllegalStateException("estimated");
                }

                @Override
                public void onRejected(RejectedEvent event) {
                    throw new IllegalStateException("rejected");
                }

                @Override
                public void onCompleted(QlyroReport report) {
                    throw new IllegalStateException("completed");
                }
            };
            List<String> warnings = new ArrayList<>();
            Instrumentation instrumentation = new QlyroInstrumentation(
                    MEASURE,
                    NoopBudget.INSTANCE,
                    List.of(broken, listener),
                    null,
                    (failed, e) -> warnings.add(failed.getClass().getName() + ": " + e.getMessage()));

            Run first = bookstore.execute(instrumentation, Bookstore.HOME);
            Run second = bookstore.execute(instrumentation, Bookstore.HOME_100);

            assertThat(first.result().getErrors()).isEmpty();
            assertThat(first.cost()).containsEntry("actual", 42L);
            assertThat(second.result().getErrors()).isEmpty();
            assertThat(warnings).containsExactly(broken.getClass().getName() + ": estimated");
            assertThat(listener.of(QlyroReport.class)).hasSize(2);
            assertThat(listener.of(RejectedEvent.class)).hasSize(1);
        }

        @Test
        void defaultListenerMethodsDoNothing() {
            Instrumentation instrumentation =
                    new QlyroInstrumentation(ENFORCE, new FakeBudget(1000, 50, 10), List.of(new QlyroListener() {}));

            Run rejected = bookstore.execute(instrumentation, Bookstore.HOME_100);
            Run throttled = bookstore.execute(instrumentation, Bookstore.HOME);

            assertThat(onlyError(rejected).getErrorType()).isEqualTo(QlyroErrorType.COST_LIMIT_EXCEEDED);
            assertThat(onlyError(throttled).getErrorType()).isEqualTo(QlyroErrorType.THROTTLED);
        }

        @Test
        void defaultWarningLogsWithoutFailing() {
            QlyroListener broken = new QlyroListener() {
                @Override
                public void onCompleted(QlyroReport report) {
                    throw new IllegalStateException("completed");
                }
            };

            Run run = bookstore.execute(
                    new QlyroInstrumentation(ENFORCE, NoopBudget.INSTANCE, List.of(broken)), Bookstore.HOME);

            assertThat(run.result().getErrors()).isEmpty();
        }
    }

    @Test
    void overridesNoPerFieldHook() {
        Set<String> instrumentationMethods = Arrays.stream(Instrumentation.class.getMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());

        Set<String> overridden = Arrays.stream(QlyroInstrumentation.class.getDeclaredMethods())
                .filter(method -> !method.isSynthetic() && !method.isBridge())
                .map(Method::getName)
                .filter(instrumentationMethods::contains)
                .collect(Collectors.toSet());

        assertThat(overridden)
                .containsExactlyInAnyOrder("createStateAsync", "beginExecuteOperation", "instrumentExecutionResult")
                .doesNotContain(
                        "beginFieldFetch",
                        "beginFieldFetching",
                        "beginFieldExecution",
                        "beginFieldCompletion",
                        "beginFieldListCompletion",
                        "beginDeferredField",
                        "beginSubscribedFieldEvent",
                        "beginExecuteObject",
                        "beginExecutionStrategy",
                        "instrumentDataFetcher");
    }
}
