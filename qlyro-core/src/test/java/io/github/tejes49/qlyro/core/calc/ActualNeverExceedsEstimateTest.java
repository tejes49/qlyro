package io.github.tejes49.qlyro.core.calc;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.normalized.ExecutableNormalizedOperation;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.calc.Fixtures.Priced;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * CLAUDE.md §9 Phase 2: for responses whose list lengths do not exceed the estimated sizes, and
 * non-negative weights, the actual cost never exceeds the estimate, in both models.
 */
class ActualNeverExceedsEstimateTest {

    /** Bookstore-like schema plus an interface, a union, nullable fields and an unsized list. */
    private static final String SDL = """
            interface Media { id: ID }
            type Book implements Media @cost(weight: 3) { id: ID  pages: Int @cost(weight: 2) }
            type Film implements Media { id: ID  minutes: Int }
            union Result = Book | Film
            type ProductConnection { edges: [ProductEdge!]!  pageInfo: PageInfo! }
            type ProductEdge { node: Product }
            type PageInfo { hasNextPage: Boolean! }
            type Product {
              name: String
              stock: Int @cost(weight: 3)
              reviews(first: Int!): [Review] @listSize(slicingArguments: ["first"])
              related: [Media] @listSize(assumedSize: 3)
            }
            type Review { rating: Int  author: User }
            type User { name: String }
            type Query {
              products(first: Int = 20): ProductConnection
                @listSize(slicingArguments: ["first"], sizedFields: ["edges"])
              search(tag: String @cost(weight: 1)): [Result] @listSize(assumedSize: 4)
              tags: [String]
            }
            """;

    private static final String OPERATION = """
            query ($first: Int, $reviews: Int!) {
              products(first: $first) {
                edges { node { name stock
                  reviews(first: $reviews) { rating author { name } }
                  related { id ... on Book { pages } ... on Film { minutes } __typename }
                } }
                pageInfo { hasNextPage }
              }
              search(tag: "x") { ... on Book { pages } ... on Film { minutes } }
              tags
            }
            """;

    @Property(tries = 300)
    void federation(
            @ForAll @IntRange(min = 0, max = 12) int first,
            @ForAll @IntRange(min = 0, max = 6) int reviews,
            @ForAll long seed) {
        check(CostModelKind.FEDERATION, first, reviews, seed);
    }

    @Property(tries = 300)
    void ibm(
            @ForAll @IntRange(min = 0, max = 12) int first,
            @ForAll @IntRange(min = 0, max = 6) int reviews,
            @ForAll long seed) {
        check(CostModelKind.IBM, first, reviews, seed);
    }

    private static void check(CostModelKind kind, int first, int reviews, long seed) {
        Priced priced = Priced.of(
                SDL, QlyroConfig.builder().costModel(kind).defaultListSize(5).build());
        ExecutableNormalizedOperation operation =
                priced.normalize(OPERATION, Map.of("first", first, "reviews", reviews));
        Random random = new Random(seed);

        double estimated = CostCalculator.estimate(operation, priced.model(), priced.config())
                .total();
        double actual = CostCalculator.actual(operation, priced.model(), priced.config(), data(random, first, reviews))
                .total();

        assertThat(actual).isLessThanOrEqualTo(estimated);
    }

    private static Map<String, Object> data(Random random, int first, int reviews) {
        Map<String, Object> data = new HashMap<>();
        if (random.nextInt(10) > 0) {
            List<Object> edges = new ArrayList<>();
            for (int i = random.nextInt(first + 1); i > 0; i--) {
                Map<String, Object> edge = new HashMap<>(); // the node may be null
                edge.put("node", maybeNull(random, product(random, reviews)));
                edges.add(edge);
            }
            data.put("products", Map.of("edges", edges, "pageInfo", Map.of("hasNextPage", random.nextBoolean())));
        } else {
            data.put("products", null);
        }
        List<Object> search = new ArrayList<>();
        for (int i = random.nextInt(4 + 1); i > 0; i--) {
            search.add(maybeNull(random, random.nextBoolean() ? Map.of("pages", 1) : Map.of("minutes", 2)));
        }
        data.put("search", search);
        List<Object> tags = new ArrayList<>();
        for (int i = random.nextInt(5 + 1); i > 0; i--) {
            tags.add("t" + i);
        }
        if (random.nextBoolean()) {
            data.put("tags", tags); // sometimes missing altogether
        }
        return data;
    }

    private static Map<String, Object> product(Random random, int reviews) {
        Map<String, Object> product = new HashMap<>();
        product.put("name", "p");
        product.put("stock", random.nextBoolean() ? 1 : null);
        List<Object> list = new ArrayList<>();
        for (int i = random.nextInt(reviews + 1); i > 0; i--) {
            list.add(maybeNull(random, Map.of("rating", 5, "author", Map.of("name", "u"))));
        }
        product.put("reviews", random.nextInt(8) == 0 ? null : list);
        List<Object> related = new ArrayList<>();
        for (int i = random.nextInt(3 + 1); i > 0; i--) {
            boolean book = random.nextBoolean();
            related.add(
                    book
                            ? Map.of("__typename", "Book", "id", "1", "pages", 10)
                            : Map.of("__typename", "Film", "id", "2", "minutes", 90));
        }
        product.put("related", related);
        return product;
    }

    private static Object maybeNull(Random random, Object value) {
        return random.nextInt(6) == 0 ? null : value;
    }
}
