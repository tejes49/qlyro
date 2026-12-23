package io.github.tejes49.qlyro.spring;

import graphql.schema.DataFetcher;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.util.LinkedMultiValueMap;

/**
 * The reference bookstore data of CLAUDE.md §6.11 for starter tests: 4 products with 2, 0, 5 and 1
 * reviews, so {@code Home} estimates 162 and actually costs 42. Every resolver call is counted.
 */
public final class TestBookstore {

    /** The {@code Home} query of §6.11. */
    public static final String HOME = """
            query Home {
              products(first: 10) {
                edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
                pageInfo { hasNextPage }
              }
            }
            """;

    private static final int[] REVIEW_COUNTS = {2, 0, 5, 1};

    private TestBookstore() {}

    /**
     * Wiring for the schema in {@code src/test/resources/graphql}.
     *
     * @param resolverCalls incremented by every resolver call
     * @return the wiring configurer
     */
    public static RuntimeWiringConfigurer wiring(AtomicInteger resolverCalls) {
        return wiring(resolverCalls, () -> {});
    }

    /**
     * Wiring for the schema in {@code src/test/resources/graphql}, running a hook in every resolver.
     *
     * @param resolverCalls incremented by every resolver call
     * @param duringExecution run by every resolver call, before it resolves
     * @return the wiring configurer
     */
    public static RuntimeWiringConfigurer wiring(AtomicInteger resolverCalls, Runnable duringExecution) {
        return builder -> builder.type(
                        "Query",
                        type -> type.dataFetcher("products", counted(resolverCalls, duringExecution, env -> {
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
                                .dataFetcher("featured", counted(resolverCalls, duringExecution, env -> products())))
                .type(
                        "Product",
                        type -> type.dataFetcher("reviews", counted(resolverCalls, duringExecution, env -> {
                            Map<String, Object> product = Objects.requireNonNull(env.getSource());
                            @SuppressWarnings("unchecked")
                            List<Object> reviews = (List<Object>) product.get("allReviews");
                            int first = env.getArgument("first");
                            return reviews.subList(0, Math.min(first, reviews.size()));
                        })));
    }

    /**
     * A GraphQL HTTP request.
     *
     * @param query the document
     * @param headers request headers
     * @return the request
     */
    public static WebGraphQlRequest request(String query, HttpHeaders headers) {
        return new WebGraphQlRequest(
                URI.create("http://localhost/graphql"),
                headers,
                new LinkedMultiValueMap<>(),
                new InetSocketAddress("127.0.0.1", 54321),
                Map.of(),
                Map.of("query", query),
                "1",
                Locale.ENGLISH);
    }

    private static DataFetcher<Object> counted(
            AtomicInteger calls, Runnable duringExecution, DataFetcher<Object> fetcher) {
        return env -> {
            calls.incrementAndGet();
            duringExecution.run();
            return fetcher.get(env);
        };
    }

    private static List<Map<String, Object>> products() {
        List<Map<String, Object>> products = new ArrayList<>();
        for (int i = 0; i < REVIEW_COUNTS.length; i++) {
            List<Object> reviews = new ArrayList<>();
            for (int r = 0; r < REVIEW_COUNTS[i]; r++) {
                reviews.add(Map.of("rating", 5, "author", Map.of("name", "Reader " + r)));
            }
            Map<String, Object> product = new HashMap<>();
            product.put("id", String.valueOf(i + 1));
            product.put("name", "Product " + (i + 1));
            product.put("price", Map.of("amount", 10.0 * (i + 1), "currency", "EUR"));
            product.put("stock", 7);
            product.put("allReviews", reviews);
            products.add(product);
        }
        return products;
    }
}
