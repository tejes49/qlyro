package io.github.tejes49.qlyro.core.schema;

import static io.github.tejes49.qlyro.core.schema.LintSeverity.ERROR;
import static io.github.tejes49.qlyro.core.schema.LintSeverity.INFO;
import static io.github.tejes49.qlyro.core.schema.LintSeverity.WARN;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class SchemaCostLinterTest {

    private static List<LintFinding> lint(String sdl) {
        return SchemaCostLinter.lint(TestSchemas.federation(sdl));
    }

    private static List<LintFinding> lintIbm(String sdl) {
        return SchemaCostLinter.lint(TestSchemas.ibm(sdl));
    }

    private static List<LintFinding> withCode(List<LintFinding> findings, String code) {
        return findings.stream().filter(f -> f.code().equals(code)).toList();
    }

    @Nested
    class Errors {

        @Test
        void slicingArgumentThatDoesNotExist() {
            List<LintFinding> found = withCode(
                    lint("type Query { items(first: Int): [Int] @listSize(slicingArguments: [\"limit\"]) }"),
                    SchemaCostLinter.INVALID_SLICING_ARGUMENT);

            assertThat(found).singleElement().satisfies(f -> {
                assertThat(f.severity()).isEqualTo(ERROR);
                assertThat(f.coordinate()).isEqualTo("Query.items");
                assertThat(f.message()).contains("\"limit\"", "Query.items");
            });
        }

        @Test
        void slicingArgumentThatIsNeitherIntNorList() {
            List<LintFinding> found = withCode(
                    lint("type Query { items(first: String): [Int] @listSize(slicingArguments: [\"first\"]) }"),
                    SchemaCostLinter.INVALID_SLICING_ARGUMENT);

            assertThat(found)
                    .singleElement()
                    .satisfies(f -> assertThat(f.message()).contains("String", "Int"));
        }

        @Test
        void slicingArgumentPathsIntoInputObjects() {
            String sdl = """
                    input Page { first: Int  cursor: String  inner: Inner }
                    input Inner { size: Int }
                    type Query {
                      ok(page: Page): [Int] @listSize(slicingArguments: ["page.first", "page.inner.size"], requireOneSlicingArgument: false)
                      ids(ids: [ID!]!): [Int] @listSize(slicingArguments: ["ids"])
                      badLeaf(page: Page): [Int] @listSize(slicingArguments: ["page.cursor"])
                      badField(page: Page): [Int] @listSize(slicingArguments: ["page.last"])
                      badParent(first: Int): [Int] @listSize(slicingArguments: ["first.value"])
                    }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.INVALID_SLICING_ARGUMENT))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Query.badLeaf", "Query.badField", "Query.badParent");
        }

        @Test
        void sizedFieldThatIsUnknownOrNotAList() {
            String sdl = """
                    type Conn { edges: [Int]  total: Int }
                    type Query {
                      a: Conn @listSize(sizedFields: ["nodes"], assumedSize: 5)
                      b: Conn @listSize(sizedFields: ["total"], assumedSize: 5)
                      c: Int @listSize(sizedFields: ["x"], assumedSize: 5)
                      ok: Conn @listSize(sizedFields: ["edges"], assumedSize: 5)
                    }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.INVALID_SIZED_FIELD))
                    .extracting(LintFinding::coordinate, LintFinding::severity)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("Query.a", ERROR),
                            org.assertj.core.groups.Tuple.tuple("Query.b", ERROR),
                            org.assertj.core.groups.Tuple.tuple("Query.c", ERROR));
        }

        @Test
        void listSizeOnANonListFieldWithoutSizedFields() {
            List<LintFinding> found = withCode(
                    lint("type Query { one: Int @listSize(assumedSize: 5) }"), SchemaCostLinter.LIST_SIZE_ON_NON_LIST);

            assertThat(found).singleElement().satisfies(f -> {
                assertThat(f.severity()).isEqualTo(ERROR);
                assertThat(f.coordinate()).isEqualTo("Query.one");
            });
        }

        @Test
        void assumedSizeWithSlicingArgumentsWhenRequireOneIsTrue() {
            List<LintFinding> found = withCode(
                    lint(
                            "type Query { items(first: Int): [Int] @listSize(assumedSize: 5, slicingArguments: [\"first\"]) }"),
                    SchemaCostLinter.ASSUMED_SIZE_WITH_SLICING_ARGUMENTS);

            assertThat(found).singleElement().satisfies(f -> {
                assertThat(f.severity()).isEqualTo(ERROR);
                assertThat(f.message()).contains("requireOneSlicingArgument");
            });
        }

        @Test
        void assumedSizeWithSlicingArgumentsWhenASlicingArgumentHasADefault() {
            String sdl = """
                    type Query {
                      items(first: Int = 10): [Int]
                        @listSize(assumedSize: 5, slicingArguments: ["first"], requireOneSlicingArgument: false)
                      allowed(first: Int): [Int]
                        @listSize(assumedSize: 5, slicingArguments: ["first"], requireOneSlicingArgument: false)
                    }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.ASSUMED_SIZE_WITH_SLICING_ARGUMENTS))
                    .singleElement()
                    .satisfies(f -> {
                        assertThat(f.coordinate()).isEqualTo("Query.items");
                        assertThat(f.message()).contains("default");
                    });
        }

        @Test
        void nonNumericWeightOnEveryCostLocation() {
            String sdl = """
                    scalar S @cost(weight: "x1")
                    enum E @cost(weight: "x2") { A }
                    input I { f: Int @cost(weight: "x3") }
                    type T @cost(weight: "x4") { f: Int @cost(weight: "x5") }
                    type Query { t(arg: I @cost(weight: "x6")): T  s: S  e: E }
                    """;

            assertThat(withCode(lintIbm(sdl), SchemaCostLinter.INVALID_WEIGHT))
                    .allSatisfy(f -> assertThat(f.severity()).isEqualTo(ERROR))
                    .extracting(LintFinding::coordinate)
                    .containsExactlyInAnyOrder("S", "E", "I.f", "T", "T.f", "Query.t(arg:)");
        }

        @Test
        void unknownWeightOverride() {
            List<LintFinding> findings = SchemaCostLinter.lint(
                    TestSchemas.federation("type Query { a: Int }"), WeightOverrides.of(Map.of("Query.b", 1.0)));

            assertThat(withCode(findings, SchemaCostLinter.UNKNOWN_WEIGHT_OVERRIDE))
                    .singleElement()
                    .satisfies(f -> {
                        assertThat(f.severity()).isEqualTo(ERROR);
                        assertThat(f.coordinate()).isEqualTo("Query.b");
                    });
        }
    }

    @Nested
    class Warnings {

        @Test
        void listFieldWithoutSizeInformation() {
            String sdl = """
                    type Item { id: ID }
                    type Query {
                      unsized: [Item]
                      sizedFieldsOnly: [Item] @listSize(sizedFields: ["x"])
                      assumed: [Item] @listSize(assumedSize: 5)
                      sliced(first: Int): [Item] @listSize(slicingArguments: ["first"])
                    }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.UNSIZED_LIST))
                    .allSatisfy(f -> assertThat(f.severity()).isEqualTo(WARN))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Query.unsized", "Query.sizedFieldsOnly");
        }

        @Test
        void listsOfZeroCostScalarsAndEnumsAreNotReported() {
            String sdl = """
                    enum Tag { A }
                    scalar Html @cost(weight: 2)
                    type Item { id: ID }
                    union Result = Item
                    interface Node { id: ID }
                    type Query {
                      names: [String!]!
                      tags: [Tag]
                      pages: [Html]
                      scores: [Int] @cost(weight: 1)
                      results: [Result]
                      nodes: [Node]
                    }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.UNSIZED_LIST))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Query.pages", "Query.scores", "Query.results", "Query.nodes");
        }

        @Test
        void overridesDecideWhetherAScalarListCanCostSomething() {
            String sdl = "scalar Html @cost(weight: 2)\ntype Query { names: [String]  ids: [ID]  pages: [Html] }";
            List<LintFinding> findings = SchemaCostLinter.lint(
                    TestSchemas.federation(sdl),
                    WeightOverrides.of(Map.of("String", 1.0, "Query.ids", 2.0, "Html", 0.0)));

            assertThat(withCode(findings, SchemaCostLinter.UNSIZED_LIST))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Query.names", "Query.ids");
        }

        @Test
        void sizeInheritedFromAnInterfaceCounts() {
            String sdl = """
                    type Item { id: ID }
                    interface Listing { items: [Item] @listSize(assumedSize: 5) }
                    type Shop implements Listing { items: [Item] }
                    type Query { shop: Shop }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.UNSIZED_LIST)).isEmpty();
        }

        @Test
        void childrenCoveredByAParentsSizedFieldsAreNotReportedAsUnsized() {
            String sdl = """
                    type Item { id: ID }
                    interface Paged { items: [Item!]! }
                    type ItemPage implements Paged { items: [Item!]!  other: [Item] }
                    type OtherPage implements Paged { items: [Item!]! }
                    type Query {
                      page(first: Int): ItemPage @listSize(slicingArguments: ["first"], sizedFields: ["items"])
                      paged(first: Int): Paged @listSize(slicingArguments: ["first"], sizedFields: ["items"])
                    }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.UNSIZED_LIST))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("ItemPage.other");
        }

        @Test
        void costOnAnInterfaceFieldIsIgnored() {
            String sdl = """
                    interface Node { id: ID! @cost(weight: 5) }
                    type Book implements Node { id: ID! }
                    type Query { node: Node }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.INTERFACE_FIELD_COST))
                    .singleElement()
                    .satisfies(f -> {
                        assertThat(f.severity()).isEqualTo(WARN);
                        assertThat(f.coordinate()).isEqualTo("Node.id");
                        assertThat(f.message()).contains("ignored");
                    });
        }

        @Test
        void negativeWeightsFromCostAndOverrides() {
            String sdl = """
                    input Approx { approx: Boolean @cost(weight: "-12.0") }
                    type Query { a(x: Approx): Int  b: Int }
                    """;
            List<LintFinding> findings =
                    SchemaCostLinter.lint(TestSchemas.ibm(sdl), WeightOverrides.of(Map.of("Query.b", -1.0)));

            assertThat(withCode(findings, SchemaCostLinter.NEGATIVE_WEIGHT))
                    .allSatisfy(f -> assertThat(f.severity()).isEqualTo(WARN))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Approx.approx", "Query.b");
        }

        @Test
        void interfacesDeclaringDifferentListSizesForTheSameField() {
            String sdl = """
                    type Item { id: ID }
                    interface Zeta { items: [Item] @listSize(assumedSize: 10) }
                    interface Alpha { items: [Item] @listSize(assumedSize: 5) }
                    interface Same { items: [Item] @listSize(assumedSize: 10) }
                    type Conflict implements Zeta & Alpha { items: [Item] }
                    type ConflictOwn implements Zeta & Alpha { items: [Item] @listSize(assumedSize: 3) }
                    type Agree implements Zeta & Same { items: [Item] }
                    type Query { a: Conflict  b: ConflictOwn  c: Agree }
                    """;

            assertThat(withCode(lint(sdl), SchemaCostLinter.CONFLICTING_INTERFACE_LIST_SIZE))
                    .allSatisfy(f -> assertThat(f.severity()).isEqualTo(WARN))
                    .satisfiesExactly(
                            f -> {
                                assertThat(f.coordinate()).isEqualTo("Conflict.items");
                                assertThat(f.message()).contains("Zeta, Alpha", "@listSize of Zeta applies");
                            },
                            f -> {
                                assertThat(f.coordinate()).isEqualTo("ConflictOwn.items");
                                assertThat(f.message()).contains("own @listSize applies");
                            });
        }

        @Test
        void connectionTypeWithoutSizedFields() {
            String sdl = """
                    type ItemEdge { id: ID }
                    type ItemConnection { edges: [ItemEdge!]! }
                    type Query {
                      bare: ItemConnection
                      sliced(first: Int): ItemConnection @listSize(slicingArguments: ["first"])
                      good(first: Int): ItemConnection @listSize(slicingArguments: ["first"], sizedFields: ["edges"])
                    }
                    """;
            List<LintFinding> findings = lint(sdl);

            assertThat(withCode(findings, SchemaCostLinter.CONNECTION_WITHOUT_SIZED_FIELDS))
                    .allSatisfy(f -> assertThat(f.severity()).isEqualTo(WARN))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Query.bare", "Query.sliced");
            // the slicing-only field also makes "sliced" a list-size-on-non-list error
            assertThat(withCode(findings, SchemaCostLinter.LIST_SIZE_ON_NON_LIST))
                    .extracting(LintFinding::coordinate)
                    .containsExactly("Query.sliced");
        }
    }

    @Test
    void infoCountsPricedCoordinates() {
        String sdl = """
                type Item @cost(weight: 2) { id: ID @cost(weight: 1) }
                type Query { items(first: Int @cost(weight: 1)): [Item] @listSize(slicingArguments: ["first"]) @cost(weight: 3) }
                """;
        List<LintFinding> findings = SchemaCostLinter.lint(
                TestSchemas.federation(sdl), WeightOverrides.of(Map.of("Query.items", 4.0, "ID", 0.0)));

        // Item, Item.id, Query.items(first:), Query.items (@cost + @listSize + override), ID (override)
        assertThat(withCode(findings, SchemaCostLinter.PRICED_COORDINATES))
                .singleElement()
                .satisfies(f -> {
                    assertThat(f.severity()).isEqualTo(INFO);
                    assertThat(f.coordinate()).isNull();
                    assertThat(f.message())
                            .startsWith("5 schema coordinates priced")
                            .contains("@cost: 4", "@listSize: 1", "weight overrides: 2");
                });
    }

    @Test
    void ordersFindingsBySeverity() {
        String sdl = """
                type Item { id: ID }
                type Query { a: [Item]  b: Int @listSize(assumedSize: 1) }
                """;

        assertThat(lint(sdl)).extracting(LintFinding::severity).containsExactly(ERROR, WARN, INFO);
        assertThat(lint(sdl).get(0).toString()).startsWith("ERROR [list-size-on-non-list]");
    }
}
