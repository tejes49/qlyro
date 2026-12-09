package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Weights set by configuration ({@code qlyro.weights.*}), which take precedence over {@code @cost}
 * (CLAUDE.md §6.3).
 *
 * <p>Keys are schema coordinates: {@code "Type.field"} for a field of an object type, or
 * {@code "Type"} for an object, scalar or enum type. Any other key (unknown type or field, interface,
 * union or input type, malformed text) is reported by {@link #unknownCoordinates(GraphQLSchema)} and
 * makes {@link CostModelFactory#from(GraphQLSchema, WeightOverrides)} fail.
 */
public final class WeightOverrides {

    private static final WeightOverrides NONE = new WeightOverrides(Map.of());
    private static final Pattern COORDINATE = Pattern.compile("[_A-Za-z][_0-9A-Za-z]*(\\.[_A-Za-z][_0-9A-Za-z]*)?");

    private final Map<String, Double> weights;

    private WeightOverrides(Map<String, Double> weights) {
        this.weights = weights;
    }

    /**
     * Creates overrides from a coordinate → weight map.
     *
     * @param weights weights by coordinate; keys and values must not be null
     * @return the overrides, preserving the map's iteration order
     * @throws IllegalArgumentException if a weight is not finite
     */
    public static WeightOverrides of(Map<String, Double> weights) {
        Map<String, Double> copy = new LinkedHashMap<>();
        weights.forEach((key, weight) -> {
            Objects.requireNonNull(key, "coordinate");
            Objects.requireNonNull(weight, () -> "weight for " + key);
            if (!Double.isFinite(weight)) {
                throw new IllegalArgumentException("Weight override for " + key + " must be finite, got " + weight);
            }
            copy.put(key, weight);
        });
        return copy.isEmpty() ? NONE : new WeightOverrides(Collections.unmodifiableMap(copy));
    }

    /**
     * Returns the empty overrides.
     *
     * @return overrides with no entries
     */
    public static WeightOverrides none() {
        return NONE;
    }

    /**
     * Looks up the override for a coordinate.
     *
     * @param coordinate {@code "Type.field"} or {@code "Type"}
     * @return the weight, or empty if not overridden
     */
    public OptionalDouble find(String coordinate) {
        Double weight = weights.get(coordinate);
        return weight == null ? OptionalDouble.empty() : OptionalDouble.of(weight);
    }

    /**
     * Returns all overrides.
     *
     * @return an unmodifiable coordinate → weight map
     */
    public Map<String, Double> asMap() {
        return weights;
    }

    /**
     * Tells whether there are no overrides.
     *
     * @return {@code true} if empty
     */
    public boolean isEmpty() {
        return weights.isEmpty();
    }

    /**
     * Lists the keys that do not name an overridable coordinate of the schema.
     *
     * @param schema the schema to check against
     * @return the invalid keys, in iteration order; empty if all are valid
     */
    public List<String> unknownCoordinates(GraphQLSchema schema) {
        List<String> unknown = new ArrayList<>();
        for (String key : weights.keySet()) {
            if (!isOverridable(schema, key)) {
                unknown.add(key);
            }
        }
        return unknown;
    }

    private static boolean isOverridable(GraphQLSchema schema, String key) {
        if (!COORDINATE.matcher(key).matches() || key.startsWith("__")) {
            return false;
        }
        int dot = key.indexOf('.');
        GraphQLType type = schema.getType(dot < 0 ? key : key.substring(0, dot));
        if (dot < 0) {
            return type instanceof GraphQLObjectType
                    || type instanceof GraphQLScalarType
                    || type instanceof GraphQLEnumType;
        }
        return type instanceof GraphQLObjectType object && object.getFieldDefinition(key.substring(dot + 1)) != null;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof WeightOverrides that && weights.equals(that.weights);
    }

    @Override
    public int hashCode() {
        return weights.hashCode();
    }

    @Override
    public String toString() {
        return "WeightOverrides" + weights;
    }
}
