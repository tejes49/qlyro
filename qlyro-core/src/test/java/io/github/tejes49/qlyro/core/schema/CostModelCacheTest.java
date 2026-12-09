package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.schema.GraphQLSchema;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class CostModelCacheTest {

    private static final String SDL = "type Query { a: Int @cost(weight: 2) }";

    @Test
    void returnsTheSameModelForTheSameSchemaInstance() {
        CostModelCache cache = new CostModelCache(WeightOverrides.none());
        GraphQLSchema schema = TestSchemas.federation(SDL);

        assertThat(cache.get(schema)).isSameAs(cache.get(schema));
    }

    @Test
    void rebuildsForANewSchemaInstanceEvenIfEqual() {
        CostModelCache cache = new CostModelCache(WeightOverrides.none());
        GraphQLSchema first = TestSchemas.federation(SDL);
        GraphQLSchema second = TestSchemas.federation(SDL);

        CostModel firstModel = cache.get(first);
        CostModel secondModel = cache.get(second);

        assertThat(secondModel).isNotSameAs(firstModel);
        assertThat(cache.get(second)).isSameAs(secondModel);
        assertThat(cache.get(first)).isNotSameAs(firstModel); // single entry: first was evicted
    }

    @Test
    void appliesItsOverrides() {
        CostModelCache cache = new CostModelCache(WeightOverrides.of(Map.of("Query.a", 9.0)));

        assertThat(cache.get(TestSchemas.federation(SDL)).fieldWeight("Query", "a", "Int"))
                .isEqualTo(9.0);
    }

    @Test
    void isSafeUnderConcurrentAccess() throws Exception {
        CostModelCache cache = new CostModelCache(WeightOverrides.none());
        GraphQLSchema schema = TestSchemas.federation(SDL);
        Set<CostModel> seen = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (int i = 0; i < 64; i++) {
                pool.submit(() -> {
                    start.await();
                    seen.add(cache.get(schema));
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(seen)
                .allSatisfy(model ->
                        assertThat(model.fieldWeight("Query", "a", "Int")).isEqualTo(2.0));
        assertThat(cache.get(schema)).isSameAs(cache.get(schema));
    }
}
