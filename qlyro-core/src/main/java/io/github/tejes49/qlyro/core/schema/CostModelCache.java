package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLSchema;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/**
 * Single-entry identity cache from a {@code GraphQLSchema} to its {@link CostModel}.
 *
 * <p>A server normally has one schema for its lifetime, so the model is built once. When a different
 * schema instance arrives (identity, not equality, e.g. after a reload) the model is rebuilt and
 * replaces the previous entry. Thread-safe: concurrent first calls may build the model more than
 * once, which is harmless because building is deterministic.
 */
public final class CostModelCache {

    private final WeightOverrides overrides;
    private final AtomicReference<@Nullable Entry> entry = new AtomicReference<>();

    /**
     * Creates a cache that builds models with the given overrides.
     *
     * @param overrides configured weights
     */
    public CostModelCache(WeightOverrides overrides) {
        this.overrides = overrides;
    }

    /**
     * Returns the model for a schema, building it if this schema instance is not the cached one.
     *
     * @param schema the schema
     * @return the model
     * @throws IllegalArgumentException as {@link CostModelFactory#from(GraphQLSchema, WeightOverrides)}
     */
    public CostModel get(GraphQLSchema schema) {
        Entry current = entry.get();
        if (current != null && current.schema() == schema) {
            return current.model();
        }
        CostModel model = CostModelFactory.from(schema, overrides);
        entry.set(new Entry(schema, model));
        return model;
    }

    private record Entry(GraphQLSchema schema, CostModel model) {}
}
