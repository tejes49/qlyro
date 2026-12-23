package io.github.tejes49.qlyro.core.calc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What the actual-cost walk reports to a {@link ListSizeObserver} (CLAUDE.md §9 Phase 6). */
class SizeProbeTest {

    private static final String SDL = """
            type Query {
              products(first: Int = 20): ProductConnection!
                @listSize(slicingArguments: ["first"], sizedFields: ["edges"])
              featured: [Product!]! @listSize(assumedSize: 50)
              tags: [String!]!
              matrix: [[Product]] @listSize(assumedSize: 3)
              page: Page! @listSize(assumedSize: 5, sizedFields: ["items"])
              search(first: Int, last: Int): [Product!]!
                @listSize(slicingArguments: ["first", "last"], requireOneSlicingArgument: false)
            }
            type Page { items: [Product!]!  total: Int! }
            type ProductConnection { edges: [ProductEdge!]! }
            type ProductEdge { node: Product! }
            type Product {
              name: String!
              reviews(first: Int!): [Review!]! @listSize(slicingArguments: ["first"])
            }
            type Review { rating: Int! }
            """;

    private final Fixtures.Priced priced = Fixtures.Priced.of(SDL, Fixtures.FEDERATION);
    private final List<String> observed = new ArrayList<>();
    private final ListSizeObserver observer = new ListSizeObserver() {
        @Override
        public void recordAssumed(String coordinate, long length) {
            observed.add(coordinate + " assumed " + length);
        }

        @Override
        public void recordSliced(String coordinate, long requested, long length) {
            observed.add(coordinate + " sliced " + requested + " -> " + length);
        }
    };

    private static Map<String, Object> product(int reviews) {
        List<Object> list = new ArrayList<>();
        for (int i = 0; i < reviews; i++) {
            list.add(Map.of("rating", 5));
        }
        return Map.of("name", "p", "reviews", list);
    }

    private CostResult actual(String operation, Object data) {
        return CostCalculator.actual(
                priced.normalize(operation, Map.of()), priced.model(), priced.config(), data, false, observer);
    }

    @Test
    void reportsEveryListUnderTheCoordinateThatSizesIt() {
        String operation = """
                {
                  products(first: 10) { edges { node { name reviews(first: 5) { rating } } } }
                  featured { name }
                  other: featured { name }
                  tags
                  matrix { name }
                  page { items { name } total }
                }
                """;
        Map<String, Object> data = Map.of(
                "products", Map.of("edges", List.of(Map.of("node", product(1)), Map.of("node", product(3)))),
                "featured", List.of(Map.of("name", "a"), Map.of("name", "b"), Map.of("name", "c")),
                "other", List.of(Map.of("name", "a"), Map.of("name", "b")),
                "tags", List.of("x", "y", "z", "w"),
                "matrix", List.of(List.of(Map.of("name", "a"), Map.of("name", "b")), List.of(Map.of("name", "c"))),
                "page", Map.of("items", List.of(Map.of("name", "a"), Map.of("name", "b")), "total", 2));

        actual(operation, data);

        assertThat(observed)
                .containsExactlyInAnyOrder(
                        "Query.products sliced 10 -> 2", // the sized child edges, under products
                        "Product.reviews sliced 5 -> 1",
                        "Product.reviews sliced 5 -> 3",
                        "Query.featured assumed 3",
                        "Query.featured assumed 2", // an alias is its own list
                        "Query.tags assumed 4", // default list size
                        "Query.matrix assumed 2", // nested lists: outer length only
                        "Query.page assumed 2"); // sizedFields with assumedSize
    }

    @Test
    void usesTheSchemaDefaultOfAnOmittedSlicingArgument() {
        actual("{ products { edges { node { name } } } }", Map.of("products", Map.of("edges", List.of())));

        assertThat(observed).containsExactly("Query.products sliced 20 -> 0");
    }

    @Test
    void omittedOptionalSlicingArgumentsFallBackToAnAssumedObservation() {
        actual("{ search { name } }", Map.of("search", List.of(Map.of("name", "a"))));
        actual("{ search(first: 2, last: 7) { name } }", Map.of("search", List.of(Map.of("name", "a"))));

        assertThat(observed).containsExactly("Query.search assumed 1", "Query.search sliced 7 -> 1");
    }

    @Test
    void nullAndMissingListsAreNotObserved() {
        Map<String, Object> data = new java.util.HashMap<>();
        data.put("featured", null);
        data.put("page", Map.of("total", 0)); // sized child not in the data

        actual("{ featured { name } page { items { name } total } tags }", data);

        assertThat(observed).isEmpty();
    }

    @Test
    void observingDoesNotChangeTheActualCost() {
        String operation = "{ products(first: 10) { edges { node { name reviews(first: 5) { rating } } } } tags }";
        Map<String, Object> data =
                Map.of("products", Map.of("edges", List.of(Map.of("node", product(2)))), "tags", List.of("x"));

        CostResult observedCost = actual(operation, data);
        CostResult plain = priced.actual(operation, data);

        assertThat(observedCost.total()).isEqualTo(plain.total());
        assertThat(CostCalculator.actual(
                                priced.normalize(operation, Map.of()),
                                priced.model(),
                                priced.config(),
                                data,
                                false,
                                null)
                        .total())
                .isEqualTo(plain.total());
    }

    @Test
    void noDataMeansNoObservations() {
        actual("{ featured { name } }", "not a map");

        assertThat(observed).isEmpty();
    }
}
