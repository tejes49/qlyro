package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import graphql.schema.GraphQLSchema;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WeightOverridesTest {

    private static final GraphQLSchema SCHEMA = TestSchemas.federation("""
            interface Node { id: ID! }
            type Book implements Node { id: ID! title: String }
            union Result = Book
            input Filter { q: String }
            enum Genre { FICTION }
            scalar Date
            type Query { book(filter: Filter): Book  search: [Result]  node: Node  genre: Genre  today: Date }
            """);

    @Test
    void acceptsObjectFieldsAndObjectScalarEnumTypes() {
        WeightOverrides overrides = WeightOverrides.of(
                Map.of("Query.book", 5.0, "Book.title", 2.0, "Book", 3.0, "Genre", 1.0, "Date", 1.0, "String", 0.5));

        assertThat(overrides.unknownCoordinates(SCHEMA)).isEmpty();
        assertThat(overrides.find("Query.book")).hasValue(5.0);
        assertThat(overrides.find("Query.search")).isEmpty();
        assertThat(overrides.isEmpty()).isFalse();
    }

    @Test
    void listsEveryUnknownOrNonOverridableCoordinateInOrder() {
        Map<String, Double> weights = new LinkedHashMap<>();
        weights.put("Query.missing", 1.0); // unknown field
        weights.put("Missing", 1.0); // unknown type
        weights.put("Node", 1.0); // interface type
        weights.put("Node.id", 1.0); // interface field
        weights.put("Result", 1.0); // union
        weights.put("Filter", 1.0); // input type
        weights.put("Filter.q", 1.0); // input field
        weights.put("Query.book.title", 1.0); // malformed
        weights.put("[Query.book]", 1.0); // brackets must be stripped by the caller
        weights.put("__Schema", 1.0); // introspection
        weights.put("Book.title", 1.0); // valid

        assertThat(WeightOverrides.of(weights).unknownCoordinates(SCHEMA))
                .containsExactly(
                        "Query.missing",
                        "Missing",
                        "Node",
                        "Node.id",
                        "Result",
                        "Filter",
                        "Filter.q",
                        "Query.book.title",
                        "[Query.book]",
                        "__Schema");
    }

    @Test
    void rejectsNonFiniteWeights() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightOverrides.of(Map.of("Book", Double.POSITIVE_INFINITY)))
                .withMessageContaining("Book");
        assertThatIllegalArgumentException().isThrownBy(() -> WeightOverrides.of(Map.of("Book", Double.NaN)));
    }

    @Test
    void emptyOverridesAreShared() {
        assertThat(WeightOverrides.of(Map.of())).isSameAs(WeightOverrides.none());
        assertThat(WeightOverrides.none().isEmpty()).isTrue();
        assertThat(WeightOverrides.none().asMap()).isEmpty();
    }

    @Test
    void equalityFollowsTheWeights() {
        assertThat(WeightOverrides.of(Map.of("Book", 2.0)))
                .isEqualTo(WeightOverrides.of(Map.of("Book", 2.0)))
                .hasSameHashCodeAs(WeightOverrides.of(Map.of("Book", 2.0)))
                .isNotEqualTo(WeightOverrides.of(Map.of("Book", 3.0)))
                .hasToString("WeightOverrides{Book=2.0}");
    }
}
