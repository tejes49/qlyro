package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.entry;

import graphql.schema.GraphQLSchema;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class CostModelFactoryTest {

    /** §6.3, one test per precedence level, highest first. */
    @Nested
    class Precedence {

        private final GraphQLSchema schema = TestSchemas.federation("""
                type Book @cost(weight: 2) { title: String  author: Author @cost(weight: 4)  pages: Int }
                type Author { name: String }
                type Query { book: Book  books: [Book] }
                """);

        @Test
        void level1FieldOverrideBeatsCostOnTheField() {
            CostModel model = CostModelFactory.from(schema, WeightOverrides.of(Map.of("Book.author", 7.0)));

            assertThat(model.fieldWeight("Book", "author", "Author")).isEqualTo(7.0);
        }

        @Test
        void level1FieldOverrideBeatsTypeOverrideAndCostOnTheType() {
            CostModel model = CostModelFactory.from(schema, WeightOverrides.of(Map.of("Query.book", 9.0, "Book", 6.0)));

            assertThat(model.fieldWeight("Query", "book", "Book")).isEqualTo(9.0);
        }

        @Test
        void level2CostOnTheFieldBeatsTypeOverride() {
            CostModel model = CostModelFactory.from(schema, WeightOverrides.of(Map.of("Author", 8.0)));

            assertThat(model.fieldWeight("Book", "author", "Author")).isEqualTo(4.0);
        }

        @Test
        void level3TypeOverrideBeatsCostOnTheType() {
            CostModel model = CostModelFactory.from(schema, WeightOverrides.of(Map.of("Book", 6.0)));

            assertThat(model.fieldWeight("Query", "book", "Book")).isEqualTo(6.0);
            assertThat(model.typeWeight("Book")).isEqualTo(6.0);
        }

        @Test
        void level3CostOnTheConcreteTypeAppliesToEveryFieldReturningIt() {
            CostModel model = CostModelFactory.from(schema);

            assertThat(model.fieldWeight("Query", "book", "Book")).isEqualTo(2.0);
            assertThat(model.fieldWeight("Query", "books", "Book")).isEqualTo(2.0);
        }

        @Test
        void level4DefaultsAreOneForObjectsAndZeroForScalarsAndEnums() {
            GraphQLSchema plain = TestSchemas.federation("""
                    enum Genre { FICTION }
                    type Book { title: String  genre: Genre  author: Author }
                    type Author { name: String }
                    type Query { book: Book }
                    """);
            CostModel model = CostModelFactory.from(plain);

            assertThat(model.fieldWeight("Query", "book", "Book")).isEqualTo(1.0);
            assertThat(model.fieldWeight("Book", "author", "Author")).isEqualTo(1.0);
            assertThat(model.fieldWeight("Book", "title", "String")).isEqualTo(0.0);
            assertThat(model.fieldWeight("Book", "genre", "Genre")).isEqualTo(0.0);
        }

        @Test
        void costOnScalarAndEnumTypesAndTheirOverrides() {
            GraphQLSchema typed = TestSchemas.federation("""
                    scalar Html @cost(weight: 3)
                    enum Genre @cost(weight: 2) { FICTION }
                    type Query { page: Html  genre: Genre  title: String }
                    """);

            CostModel model = CostModelFactory.from(typed, WeightOverrides.of(Map.of("String", 0.5)));

            assertThat(model.fieldWeight("Query", "page", "Html")).isEqualTo(3.0);
            assertThat(model.fieldWeight("Query", "genre", "Genre")).isEqualTo(2.0);
            assertThat(model.fieldWeight("Query", "title", "String")).isEqualTo(0.5);
        }
    }

    @Test
    void readsBothDialects() {
        String types = "type Query { a: Int @cost(weight: W) }";

        CostModel federation = CostModelFactory.from(TestSchemas.federation(types.replace("W", "5")));
        CostModel ibm = CostModelFactory.from(TestSchemas.ibm(types.replace("W", "\"5.0\"")));

        assertThat(federation.fieldWeight("Query", "a", "Int")).isEqualTo(5.0);
        assertThat(ibm.fieldWeight("Query", "a", "Int")).isEqualTo(5.0);
    }

    @Test
    void readsFloatWeightsWhenTheSchemaDeclaresAFloatWeight() {
        GraphQLSchema schema = TestSchemas.build("""
                directive @cost(weight: Float!) on FIELD_DEFINITION
                type Query { a: Int @cost(weight: 2.5) }
                """);

        assertThat(CostModelFactory.from(schema).fieldWeight("Query", "a", "Int"))
                .isEqualTo(2.5);
    }

    @Test
    void ignoresCostOnInterfaceFieldsAndResolvesInterfaceToImplementations() {
        GraphQLSchema schema = TestSchemas.federation("""
                interface Media { id: ID!  related: Media @cost(weight: 9) }
                type Book implements Media @cost(weight: 3) { id: ID!  related: Media }
                type Film implements Media { id: ID!  related: Media @cost(weight: 5) }
                type Query { media: Media }
                """);
        CostModel model = CostModelFactory.from(schema);

        assertThat(model.fieldWeights("Query", "media")).containsOnly(entry("Book", 3.0), entry("Film", 1.0));
        assertThat(model.fieldWeights("Media", "related")).containsOnly(entry("Book", 3.0), entry("Film", 1.0));
        assertThat(model.fieldWeights("Book", "related")).containsOnly(entry("Book", 3.0), entry("Film", 1.0));
        assertThat(model.fieldWeights("Film", "related")).containsOnly(entry("Book", 5.0), entry("Film", 5.0));
    }

    @Test
    void resolvesUnionMembersToConcreteTypes() {
        GraphQLSchema schema = TestSchemas.federation("""
                type Book @cost(weight: 4) { title: String }
                type Film { title: String }
                union SearchResult = Book | Film
                type Query { search: [SearchResult!]! }
                """);

        assertThat(CostModelFactory.from(schema).fieldWeights("Query", "search"))
                .containsOnly(entry("Book", 4.0), entry("Film", 1.0));
    }

    @Test
    void storesArgumentInputFieldAndInputTypeWeights() {
        GraphQLSchema schema = TestSchemas.ibm("""
                scalar Cursor @cost(weight: "2.0")
                enum Sort @cost(weight: "1.5") { NEWEST }
                input Filter { approx: Boolean @cost(weight: "-12.0")  after: Cursor  sort: Sort  nested: Filter  q: String }
                type Query {
                  topProducts(filter: Filter @cost(weight: "15.0"), plain: Filter, after: Cursor, sort: Sort, q: String): [String]
                }
                """);
        CostModel model = CostModelFactory.from(schema);

        assertThat(model.argumentWeight("Query", "topProducts", "filter")).isEqualTo(15.0);
        assertThat(model.argumentWeight("Query", "topProducts", "plain")).isEqualTo(1.0);
        assertThat(model.argumentWeight("Query", "topProducts", "after")).isEqualTo(2.0);
        assertThat(model.argumentWeight("Query", "topProducts", "sort")).isEqualTo(1.5);
        assertThat(model.argumentWeight("Query", "topProducts", "q")).isEqualTo(0.0);
        assertThat(model.inputFieldWeight("Filter", "approx")).isEqualTo(-12.0);
        assertThat(model.inputFieldWeight("Filter", "after")).isEqualTo(2.0);
        assertThat(model.inputFieldWeight("Filter", "sort")).isEqualTo(1.5);
        assertThat(model.inputFieldWeight("Filter", "nested")).isEqualTo(1.0);
        assertThat(model.inputFieldWeight("Filter", "q")).isEqualTo(0.0);
        assertThat(model.inputTypeWeight("Filter")).isEqualTo(1.0);
        assertThat(model.inputTypeWeight("Cursor")).isEqualTo(2.0);
        assertThat(model.inputTypeWeight("Boolean")).isEqualTo(0.0);
    }

    /** §6.6: own @cost → type override → @cost on the type → default. */
    @Nested
    class ArgumentAndInputFieldPrecedence {

        private final GraphQLSchema schema = TestSchemas.federation("""
                scalar Cursor @cost(weight: 2)
                enum Sort { NEWEST }
                input Page { after: Cursor  own: Cursor @cost(weight: 7)  sort: Sort  q: String }
                type Query { items(after: Cursor, own: Cursor @cost(weight: 7), sort: Sort, q: String, page: Page): [Int] }
                """);
        private final CostModel model =
                CostModelFactory.from(schema, WeightOverrides.of(Map.of("Cursor", 5.0, "Sort", 3.0)));

        @Test
        void costOnTheArgumentOrInputFieldBeatsTheTypeOverride() {
            assertThat(model.argumentWeight("Query", "items", "own")).isEqualTo(7.0);
            assertThat(model.inputFieldWeight("Page", "own")).isEqualTo(7.0);
        }

        @Test
        void typeOverrideBeatsCostOnTheScalarType() {
            assertThat(model.argumentWeight("Query", "items", "after")).isEqualTo(5.0);
            assertThat(model.inputFieldWeight("Page", "after")).isEqualTo(5.0);
            assertThat(model.inputTypeWeight("Cursor")).isEqualTo(5.0);
        }

        @Test
        void typeOverrideAppliesToEnumTypesWithoutCost() {
            assertThat(model.argumentWeight("Query", "items", "sort")).isEqualTo(3.0);
            assertThat(model.inputFieldWeight("Page", "sort")).isEqualTo(3.0);
        }

        @Test
        void unweightedScalarsAndInputObjectsKeepTheirDefaults() {
            assertThat(model.argumentWeight("Query", "items", "q")).isZero();
            assertThat(model.argumentWeight("Query", "items", "page")).isEqualTo(1.0);
        }

        @Test
        void inputObjectTypesCannotBeOverridden() {
            assertThat(WeightOverrides.of(Map.of("Page", 2.0)).unknownCoordinates(schema))
                    .containsExactly("Page");
        }
    }

    /** §6.4: an object field without @listSize inherits it from an implemented interface. */
    @Nested
    class InterfaceListSizeFallback {

        private final CostModel model = CostModelFactory.from(TestSchemas.federation("""
                type Item { id: ID }
                interface Zeta { items(first: Int): [Item] @listSize(slicingArguments: ["first"]) }
                interface Alpha { items(first: Int): [Item] @listSize(assumedSize: 5) }
                type Inherits implements Alpha { items(first: Int): [Item] }
                type FirstInterfaceWins implements Zeta & Alpha { items(first: Int): [Item] }
                type OwnWins implements Alpha { items(first: Int): [Item] @listSize(assumedSize: 9) }
                type Plain { items: [Item] }
                type Query { a: Inherits  b: FirstInterfaceWins  c: OwnWins  d: Plain }
                """));

        @Test
        void inheritsFromTheInterfaceWhenTheObjectFieldHasNone() {
            assertThat(model.listSize("Inherits", "items")).contains(new ListSizeSpec(5, List.of(), List.of()));
        }

        @Test
        void objectFieldWinsOverTheInterface() {
            assertThat(model.listSize("OwnWins", "items")).contains(new ListSizeSpec(9, List.of(), List.of()));
        }

        @Test
        void firstInterfaceInImplementsOrderWinsWhenSeveralDeclareOne() {
            assertThat(model.listSize("FirstInterfaceWins", "items"))
                    .contains(new ListSizeSpec(null, List.of("first"), List.of()));
        }

        @Test
        void interfacesKeepTheirOwnAndOtherFieldsHaveNone() {
            assertThat(model.listSize("Alpha", "items")).contains(new ListSizeSpec(5, List.of(), List.of()));
            assertThat(model.listSize("Plain", "items")).isEmpty();
        }
    }

    @Test
    void readsListSizeWithDirectiveDefaults() {
        GraphQLSchema schema = TestSchemas.federation("""
                type Item { id: ID }
                type Page { items: [Item] }
                type Query {
                  a(first: Int): [Item] @listSize(slicingArguments: ["first"])
                  b: [Item] @listSize(assumedSize: 7)
                  c(first: Int, last: Int): [Item] @listSize(slicingArguments: ["first", "last"], requireOneSlicingArgument: false)
                  d: Page @listSize(sizedFields: ["items"], assumedSize: 3)
                  e: [Item]
                }
                """);
        CostModel model = CostModelFactory.from(schema);

        assertThat(model.listSize("Query", "a")).contains(new ListSizeSpec(null, List.of("first"), List.of(), true));
        assertThat(model.listSize("Query", "b")).contains(new ListSizeSpec(7, List.of(), List.of(), true));
        assertThat(model.listSize("Query", "c"))
                .contains(new ListSizeSpec(null, List.of("first", "last"), List.of(), false));
        assertThat(model.listSize("Query", "d")).contains(new ListSizeSpec(3, List.of(), List.of("items"), true));
        assertThat(model.listSize("Query", "e")).isEmpty();
        assertThat(model.listSizes()).containsOnlyKeys("Query.a", "Query.b", "Query.c", "Query.d");
    }

    @Test
    void skipsIntrospectionTypes() {
        CostModel model = CostModelFactory.from(TestSchemas.federation("type Query { a: Int }"));

        assertThatIllegalArgumentException().isThrownBy(() -> model.typeWeight("__Schema"));
        assertThatIllegalArgumentException().isThrownBy(() -> model.fieldWeights("__Type", "name"));
    }

    @Test
    void rejectsNonNumericWeightNamingTheCoordinate() {
        GraphQLSchema schema = TestSchemas.ibm("type Query { users: [Int] @cost(weight: \"abc\") }");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> CostModelFactory.from(schema))
                .withMessageContaining("Query.users")
                .withMessageContaining("\"abc\"");
    }

    @Test
    void rejectsUnknownOverridesListingEveryBadKey() {
        GraphQLSchema schema = TestSchemas.federation("type Query { a: Int }");

        assertThatIllegalArgumentException()
                .isThrownBy(() -> CostModelFactory.from(
                        schema, WeightOverrides.of(Map.of("Query.b", 1.0, "Nope", 2.0, "Query.a", 3.0))))
                .withMessageContaining("Query.b")
                .withMessageContaining("Nope")
                .withMessageNotContaining("Query.a,");
    }

    @Test
    void unknownLookupsFail() {
        CostModel model = CostModelFactory.from(TestSchemas.federation("type Query { a: Int }"));

        assertThatIllegalArgumentException()
                .isThrownBy(() -> model.fieldWeight("Query", "a", "String"))
                .withMessageContaining("Query.a");
        assertThatIllegalArgumentException().isThrownBy(() -> model.fieldWeight("Query", "b", "Int"));
        assertThatIllegalArgumentException().isThrownBy(() -> model.argumentWeight("Query", "a", "x"));
        assertThatIllegalArgumentException().isThrownBy(() -> model.inputFieldWeight("In", "x"));
        assertThatIllegalArgumentException().isThrownBy(() -> model.inputTypeWeight("Query"));
    }
}
