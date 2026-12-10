package io.github.tejes49.qlyro.core.engine;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLContext;
import graphql.execution.instrumentation.Instrumentation;
import graphql.schema.DataFetcher;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscription;

/**
 * The reference bookstore (CLAUDE.md §6.11) wired to in-memory data: 4 products with 2, 0, 5 and 1
 * reviews. Test-only additions: a mutation, a subscription, and {@code search} with two slicing
 * arguments. Every resolver call is counted.
 */
final class Bookstore {

    static final String HOME = """
            query Home {
              products(first: 10) {
                edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
                pageInfo { hasNextPage }
              }
            }
            """;

    /** {@code Home} with {@code products(first: 100)}: estimate 1602 (§6.10 case 16). */
    static final String HOME_100 = HOME.replace("products(first: 10)", "products(first: 100)");

    /** Context flag: {@code Query.products} throws, so the non-null root nulls all data. */
    static final String FAIL_PRODUCTS = "test.failProducts";

    private static final String EXTRA_SDL = """
            extend type Query {
              search(first: Int, last: Int): [Product!]! @listSize(slicingArguments: ["first", "last"])
            }
            type Mutation { addReview(productId: ID!, rating: Int!): Review }
            type Subscription { productAdded: Product }
            """;

    private static final int[] REVIEW_COUNTS = {2, 0, 5, 1};

    final AtomicInteger resolverCalls = new AtomicInteger();
    final GraphQLSchema schema;

    Bookstore() {
        String sdl = read("schemas/bookstore.graphqls") + EXTRA_SDL;
        RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
                .type(
                        "Query",
                        type -> type.dataFetcher("products", counted(env -> {
                                    if (Boolean.TRUE.equals(
                                            env.getGraphQlContext().get(FAIL_PRODUCTS))) {
                                        throw new IllegalStateException("products unavailable");
                                    }
                                    int first = env.getArgument("first");
                                    List<Map<String, Object>> products = products();
                                    List<Map<String, Object>> edges = new ArrayList<>();
                                    for (Map<String, Object> product :
                                            products.subList(0, Math.min(first, products.size()))) {
                                        edges.add(Map.of("cursor", product.get("id"), "node", product));
                                    }
                                    return Map.of(
                                            "edges", edges, "pageInfo", Map.of("hasNextPage", first < products.size()));
                                }))
                                .dataFetcher("featured", counted(env -> products()))
                                .dataFetcher("search", counted(env -> products())))
                .type(
                        "Product",
                        type -> type.dataFetcher("reviews", counted(env -> {
                            Map<String, Object> product = env.getSource();
                            @SuppressWarnings("unchecked")
                            List<Object> reviews = (List<Object>)
                                    Objects.requireNonNull(product).get("allReviews");
                            int first = env.getArgument("first");
                            return reviews.subList(0, Math.min(first, reviews.size()));
                        })))
                .type(
                        "Mutation",
                        type -> type.dataFetcher("addReview", counted(env -> {
                            int rating = env.getArgument("rating");
                            return rating == 0 ? null : review(rating, "Writer");
                        })))
                .type(
                        "Subscription",
                        type -> type.dataFetcher(
                                "productAdded", counted(env -> just(products().get(0)))))
                .build();
        schema = new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(sdl), wiring);
    }

    /** One execution: its result and the request's {@code GraphQLContext}. */
    record Run(ExecutionResult result, GraphQLContext context) {

        @Nullable
        QlyroReport report() {
            return context.get(QlyroContextKeys.REPORT);
        }

        @SuppressWarnings("unchecked")
        @Nullable
        Map<String, Object> cost() {
            Map<Object, Object> extensions = result.getExtensions();
            return extensions == null ? null : (Map<String, Object>) extensions.get("cost");
        }
    }

    Run execute(Instrumentation instrumentation, String query) {
        return execute(instrumentation, query, Map.of());
    }

    Run execute(Instrumentation instrumentation, String query, Map<String, Object> context) {
        GraphQL graphQL =
                GraphQL.newGraphQL(schema).instrumentation(instrumentation).build();
        ExecutionInput input =
                ExecutionInput.newExecutionInput(query).graphQLContext(context).build();
        return new Run(graphQL.execute(input), input.getGraphQLContext());
    }

    private DataFetcher<Object> counted(DataFetcher<Object> fetcher) {
        return env -> {
            resolverCalls.incrementAndGet();
            return fetcher.get(env);
        };
    }

    private static List<Map<String, Object>> products() {
        List<Map<String, Object>> products = new ArrayList<>();
        for (int i = 0; i < REVIEW_COUNTS.length; i++) {
            List<Object> reviews = new ArrayList<>();
            for (int r = 0; r < REVIEW_COUNTS[i]; r++) {
                reviews.add(review(5, "Reader " + r));
            }
            Map<String, Object> product = new HashMap<>();
            product.put("id", String.valueOf(i + 1));
            product.put("name", "Product " + (i + 1));
            product.put("price", Map.of("amount", 10.0 * (i + 1), "currency", "EUR"));
            product.put("stock", i + 1);
            product.put("allReviews", reviews);
            products.add(product);
        }
        return products;
    }

    private static Map<String, Object> review(int rating, String author) {
        return Map.of("rating", rating, "author", Map.of("name", author));
    }

    private static <T> Publisher<T> just(T item) {
        return subscriber -> subscriber.onSubscribe(new Subscription() {
            private boolean done;

            @Override
            public void request(long n) {
                if (!done && n > 0) {
                    done = true;
                    subscriber.onNext(item);
                    subscriber.onComplete();
                }
            }

            @Override
            public void cancel() {
                done = true;
            }
        });
    }

    private static String read(String path) {
        try (InputStream in =
                Objects.requireNonNull(Bookstore.class.getClassLoader().getResourceAsStream(path), path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
