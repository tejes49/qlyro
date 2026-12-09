package io.github.tejes49.qlyro.core.calc;

import static io.github.tejes49.qlyro.core.calc.Fixtures.FEDERATION;
import static io.github.tejes49.qlyro.core.calc.Fixtures.IBM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import io.github.tejes49.qlyro.core.calc.Fixtures.Priced;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class CostCalculatorTest {

    private static final String SDL = """
            interface Media { id: ID!  title: String }
            type Book implements Media @cost(weight: 3) { id: ID!  title: String  pages: Int @cost(weight: 2) }
            type Film implements Media { id: ID!  title: String  minutes: Int }
            union SearchResult = Book | Film
            input Page { first: Int  offset: Int }
            input Window { page: Page }
            type Item { id: ID!  tags: [String]  matrix: [[Item]] }
            type Query {
              item: Item
              items(first: Int, last: Int): [Item] @listSize(slicingArguments: ["first", "last"])
              paged(window: Window): [Item] @listSize(slicingArguments: ["window.page.first"])
              optional(first: Int, last: Int): [Item]
                @listSize(slicingArguments: ["first", "last"], requireOneSlicingArgument: false)
              unsized: [Item]
              media: Media
              mediaList: [Media] @listSize(assumedSize: 4)
              search: [SearchResult] @listSize(assumedSize: 2)
              discount(code: String @cost(weight: -10)): Item
            }
            type Mutation { addItem(id: ID!): Item }
            type Subscription { itemAdded: Item }
            """;

    private final Priced federation = Priced.of(SDL, FEDERATION);
    private final Priced ibm = federation.with(IBM);

    @Nested
    class Selections {

        @Test
        void aliasesAreSeparateFields() {
            assertThat(federation.estimate("{ a: item { id }  b: item { id } }").total())
                    .isEqualTo(2);
            assertThat(federation
                            .estimate("{ a: items(first: 10) { id }  b: items(first: 10) { id } }")
                            .total())
                    .isEqualTo(20);
        }

        @Test
        void skipAndIncludeAreHonouredWithVariables() {
            String operation = "query ($skip: Boolean!, $include: Boolean!) {"
                    + " a: item @skip(if: $skip) { id }  b: item @include(if: $include) { id } }";

            assertThat(federation
                            .estimate(operation, Map.of("skip", true, "include", false))
                            .total())
                    .isZero();
            assertThat(federation
                            .estimate(operation, Map.of("skip", false, "include", true))
                            .total())
                    .isEqualTo(2);
        }

        @Test
        void fragmentsAreMergedWithTheSelection() {
            String operation = "{ item { id ...F ...F } } fragment F on Item { id tags }";

            assertThat(federation.estimate(operation).total()).isEqualTo(1);
            assertThat(federation.estimate(operation).breakdown().entries())
                    .containsOnlyKeys("Query.item", "Item.id", "Item.tags");
        }

        @Test
        void typenameAndIntrospectionAreFree() {
            assertThat(federation
                            .estimate("{ __typename item { __typename id } }")
                            .total())
                    .isEqualTo(1);
            assertThat(federation
                            .estimate("{ __schema { types { name fields { name } } } __type(name: \"Item\") { name } }")
                            .total())
                    .isZero();
        }

        @Test
        void interfaceTakesTheMaximumOverImplementations() {
            // Book: 3 + pages 2 = 5; Film: 1 + minutes 0 = 1
            String operation = "{ media { id ... on Book { pages } ... on Film { minutes } } }";

            assertThat(federation.estimate(operation).total()).isEqualTo(5);
            assertThat(ibm.estimate(operation).total()).isEqualTo(3 + 2);
            assertThat(federation
                            .estimate("{ mediaList { title ... on Book { pages } } }")
                            .total())
                    .isEqualTo(4 * 5);
        }

        @Test
        void unionTakesTheMaximumOverMembers() {
            assertThat(federation
                            .estimate("{ search { ... on Book { pages } ... on Film { minutes } } }")
                            .total())
                    .isEqualTo(2 * 5);
        }
    }

    @Nested
    class Sizes {

        @Test
        void unsizedListsUseTheDefaultListSize() {
            assertThat(federation.estimate("{ unsized { id } }").total()).isEqualTo(50);
            assertThat(federation
                            .with(FEDERATION.toBuilder().defaultListSize(7).build())
                            .estimate("{ unsized { id } }")
                            .total())
                    .isEqualTo(7);
        }

        @Test
        void slicingArgumentReachedThroughADotPath() {
            CostResult result = federation.estimate("{ paged(window: { page: { first: 6 } }) { id } }");

            // n = 6 items at 1, plus a(f) = Window 1 + page (Page) 1 + first (Int) 0 (section 6.6)
            assertThat(result.total()).isEqualTo(6 + 2);
        }

        @Test
        void slicingArgumentFromAVariable() {
            assertThat(federation
                            .estimate("query ($n: Int) { items(first: $n) { id } }", Map.of("n", 12))
                            .total())
                    .isEqualTo(12);
        }

        @Test
        void requireOneSlicingArgumentViolationIsReportedAndCostingContinuesWithTheMaximum() {
            CostResult both = federation.estimate("{ items(first: 3, last: 8) { id } }");

            assertThat(both.total()).isEqualTo(8);
            assertThat(both.slicingViolations())
                    .containsExactly(
                            new SlicingViolation("Query.items", List.of("first", "last"), List.of("first", "last")));
        }

        @Test
        void missingSlicingArgumentFallsBackToTheDefaultAndIsAViolation() {
            CostResult none = federation.estimate("{ items { id } }");

            assertThat(none.total()).isEqualTo(50);
            assertThat(none.slicingViolations())
                    .singleElement()
                    .satisfies(v -> assertThat(v.provided()).isEmpty());
        }

        @Test
        void severalSlicingArgumentsTakeTheMaximumWhenNotRequiringOne() {
            CostResult result = federation.estimate("{ optional(first: 3, last: 8) { id } }");

            assertThat(result.total()).isEqualTo(8);
            assertThat(result.slicingViolations()).isEmpty();
        }

        @Test
        void negativeSizesBecomeZeroAndSizesAreCapped() {
            assertThat(federation.estimate("{ items(first: -5) { id } }").total())
                    .isZero();
            assertThat(federation
                            .with(FEDERATION.toBuilder().maxListSize(100).build())
                            .estimate("{ items(first: 1000000) { id } }")
                            .total())
                    .isEqualTo(100);
        }

        @Test
        void innerLevelsOfNestedListsUseTheDefaultListSize() {
            // item 1 + matrix 50 x 50 items (1 each)
            assertThat(federation.estimate("{ item { matrix { id } } }").total())
                    .isEqualTo(1 + 2500);
        }
    }

    @Nested
    class OperationsAndWeights {

        @Test
        void mutationsHaveABaseCostOfTen() {
            assertThat(federation.estimate("mutation { addItem(id: 1) { id } }").total())
                    .isEqualTo(11);
            assertThat(federation
                            .actual("mutation { addItem(id: 1) { id } }", null)
                            .total())
                    .isEqualTo(10);
        }

        @Test
        void subscriptionsHaveNoBaseCostByDefault() {
            assertThat(federation.estimate("subscription { itemAdded { id } }").total())
                    .isEqualTo(1);
        }

        @Test
        void negativeArgumentWeightsClampAtFieldLevel() {
            // federation: max(0, -10 + 1) = 0; IBM: max(0, 1 - 10) + 0 = 0
            assertThat(federation.estimate("{ discount(code: \"X\") { id } }").total())
                    .isZero();
            assertThat(ibm.estimate("{ discount(code: \"X\") { id } }").total()).isZero();
            // clamping does not leak into siblings
            assertThat(federation
                            .estimate("{ discount(code: \"X\") { id } item { id } }")
                            .total())
                    .isEqualTo(1);
        }

        @Test
        void omittedAndNullArgumentsCostNothing() {
            assertThat(federation.estimate("{ discount { id } }").total()).isEqualTo(1);
            assertThat(federation.estimate("{ discount(code: null) { id } }").total())
                    .isEqualTo(1);
            assertThat(federation
                            .estimate("query ($c: String) { discount(code: $c) { id } }")
                            .total())
                    .isEqualTo(1);
        }

        @Test
        void analysisLimitsAreEnforced() {
            Priced fieldLimited =
                    federation.with(FEDERATION.toBuilder().maxFields(2).build());
            Priced depthLimited =
                    federation.with(FEDERATION.toBuilder().maxDepth(2).build());

            assertThatThrownBy(() -> fieldLimited.estimate("{ item { id tags } }"))
                    .isInstanceOfSatisfying(AnalysisLimitExceededException.class, e -> {
                        assertThat(e.limit()).isEqualTo(AnalysisLimitExceededException.Limit.MAX_FIELDS);
                        assertThat(e.max()).isEqualTo(2);
                        assertThat(e.value()).isEqualTo(3);
                        assertThat(e).hasMessage("Operation field count 3 exceeds the maximum of 2.");
                    });
            assertThatThrownBy(() -> depthLimited.estimate("{ item { matrix { id } } }"))
                    .isInstanceOfSatisfying(AnalysisLimitExceededException.class, e -> {
                        assertThat(e.limit()).isEqualTo(AnalysisLimitExceededException.Limit.MAX_DEPTH);
                        assertThat(e.max()).isEqualTo(2);
                    });
        }

        @Test
        void otherNormalizationErrorsPropagate() {
            assertThatThrownBy(() -> federation.estimate("query ($n: Int!) { items(first: $n) { id } }"))
                    .isNotInstanceOf(AnalysisLimitExceededException.class);
        }
    }

    @Nested
    class Actual {

        @Test
        void typenameSelectsTheConcreteType() {
            String operation = "{ mediaList { __typename ... on Book { pages } ... on Film { minutes } } }";
            Map<String, Object> data = Map.of(
                    "mediaList",
                    List.of(Map.of("__typename", "Film", "minutes", 90), Map.of("__typename", "Book", "pages", 300)));

            assertThat(federation.actual(operation, data).total()).isEqualTo(1 + 5);
            assertThat(federation.estimate(operation).total()).isEqualTo(4 * 5);
        }

        @Test
        void withoutTypenameTheMaximumIsUsed() {
            Map<String, Object> data = Map.of("mediaList", List.of(Map.of("title", "x"), Map.of("title", "y")));

            assertThat(federation.actual("{ mediaList { title } }", data).total())
                    .isEqualTo(2 * 3);
        }

        @Test
        void aliasedTypenameIsRecognised() {
            Map<String, Object> data = Map.of("media", Map.of("kind", "Film", "title", "x"));

            assertThat(federation
                            .actual("{ media { kind: __typename title } }", data)
                            .total())
                    .isEqualTo(1);
        }

        @Test
        void nullFieldsPayOnlyTheirArgumentsOrOwnWeight() {
            Map<String, Object> data = new HashMap<>();
            data.put("media", null);
            data.put("item", null);

            assertThat(federation
                            .actual("{ media { title } item { id } }", data)
                            .total())
                    .isZero();
            assertThat(ibm.actual("{ media { title } item { id } }", data).total())
                    .isEqualTo(3 + 1);
        }

        @Test
        void missingSubtreesCostNothing() {
            assertThat(federation
                            .actual("{ item { id } media { title } }", Map.of("item", Map.of("id", "1")))
                            .total())
                    .isEqualTo(1);
        }

        @Test
        void listLengthsComeFromTheData() {
            List<Object> withNull = new java.util.ArrayList<>(List.of(Map.of("id", "1")));
            withNull.add(null);
            Map<String, Object> data = Map.of(
                    "unsized", withNull, "item", Map.of("matrix", List.of(List.of(Map.of("id", "1")), List.of())));

            CostResult result = federation.actual("{ unsized { id } item { matrix { id } } }", data);

            assertThat(result.total()).isEqualTo(2 + 1 + 1);
            assertThat(result.breakdown().entries())
                    .contains(entry("Query.unsized", new CostBreakdown.Entry(2, 2)))
                    .contains(entry("Item.matrix", new CostBreakdown.Entry(1, 1)));
        }

        @Test
        void noDataCostsOnlyTheBaseCost() {
            assertThat(federation.actual("{ item { id } }", null).total()).isZero();
            assertThat(federation.actual("{ item { id } }", "not a map").points())
                    .isZero();
        }
    }

    @Test
    void breakdownCountsResolutionsAndInclusiveCost() {
        CostResult result = federation.estimate("{ items(first: 4) { matrix { id } } }");

        assertThat(result.breakdown().entries())
                .containsEntry("Query.items", new CostBreakdown.Entry(4, 4 + 4 * 2500))
                .containsEntry("Item.matrix", new CostBreakdown.Entry(4 * 2500, 4 * 2500))
                .containsEntry("Item.id", new CostBreakdown.Entry(4 * 2500, 0));
        assertThat(CostCalculator.estimate(
                                federation.normalize("{ item { id } }", Map.of()), federation.model(), FEDERATION)
                        .breakdown())
                .isNull();
    }
}
