package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLSchema;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Immutable pricing data for one {@code GraphQLSchema}, built by {@link CostModelFactory}.
 *
 * <p>Holds, with precedence already applied (CLAUDE.md §6.3, §6.6):
 *
 * <ul>
 *   <li>the weight {@code w(f, C)} of every field of an object or interface type, for every concrete
 *       type {@code C} its return type can resolve to;
 *   <li>the weight of every object, scalar and enum type;
 *   <li>the {@link ListSizeSpec} of every field with {@code @listSize};
 *   <li>the weight of every field argument, input field and input type.
 * </ul>
 *
 * <p>Introspection types and fields are not included. Lookups of coordinates that are not in the
 * model throw {@link IllegalArgumentException}.
 */
public final class CostModel {

    private final GraphQLSchema schema;
    private final Map<String, Map<String, Double>> fieldWeights;
    private final Map<String, Double> typeWeights;
    private final Map<String, ListSizeSpec> listSizes;
    private final Map<String, Double> argumentWeights;
    private final Map<String, Double> inputFieldWeights;
    private final Map<String, Double> inputTypeWeights;

    CostModel(
            GraphQLSchema schema,
            Map<String, Map<String, Double>> fieldWeights,
            Map<String, Double> typeWeights,
            Map<String, ListSizeSpec> listSizes,
            Map<String, Double> argumentWeights,
            Map<String, Double> inputFieldWeights,
            Map<String, Double> inputTypeWeights) {
        this.schema = schema;
        this.fieldWeights = Map.copyOf(fieldWeights);
        this.typeWeights = Map.copyOf(typeWeights);
        this.listSizes = Map.copyOf(listSizes);
        this.argumentWeights = Map.copyOf(argumentWeights);
        this.inputFieldWeights = Map.copyOf(inputFieldWeights);
        this.inputTypeWeights = Map.copyOf(inputTypeWeights);
    }

    /**
     * Returns the schema this model was built from.
     *
     * @return the schema
     */
    public GraphQLSchema schema() {
        return schema;
    }

    /**
     * Returns {@code w(f, C)}: the weight of field {@code parentType.fieldName} when it produces a
     * value of concrete type {@code concreteType}.
     *
     * @param parentType object or interface type declaring the field
     * @param fieldName field name
     * @param concreteType a type the field's unwrapped return type can resolve to
     * @return the weight
     * @throws IllegalArgumentException if the field or concrete type is not in the model
     */
    public double fieldWeight(String parentType, String fieldName, String concreteType) {
        Double weight = fieldWeights(parentType, fieldName).get(concreteType);
        if (weight == null) {
            throw new IllegalArgumentException(
                    concreteType + " is not a possible type of " + coordinate(parentType, fieldName));
        }
        return weight;
    }

    /**
     * Returns the weights of a field for every concrete type it can produce.
     *
     * @param parentType object or interface type declaring the field
     * @param fieldName field name
     * @return an unmodifiable concrete type → weight map (empty for an interface without
     *     implementations)
     * @throws IllegalArgumentException if the field is not in the model
     */
    public Map<String, Double> fieldWeights(String parentType, String fieldName) {
        return require(fieldWeights, coordinate(parentType, fieldName), "field");
    }

    /**
     * Returns the weight of an object, scalar or enum type, used when a field has no weight of its own.
     *
     * @param typeName type name
     * @return override, else {@code @cost} on the type, else 1 for objects and 0 for scalars/enums
     * @throws IllegalArgumentException if the type is not an object, scalar or enum type of the schema
     */
    public double typeWeight(String typeName) {
        return require(typeWeights, typeName, "object, scalar or enum type");
    }

    /**
     * Returns the {@code @listSize} that applies to a field: its own or, for an object-type field
     * without one, the one inherited from an implemented interface (§6.4).
     *
     * @param parentType object or interface type declaring the field
     * @param fieldName field name
     * @return the spec, or empty if the field has no {@code @listSize}
     */
    public Optional<ListSizeSpec> listSize(String parentType, String fieldName) {
        return Optional.ofNullable(listSizes.get(coordinate(parentType, fieldName)));
    }

    /**
     * Returns every {@code @listSize} that applies, including those inherited from interfaces.
     *
     * @return an unmodifiable {@code "Type.field"} → spec map
     */
    public Map<String, ListSizeSpec> listSizes() {
        return listSizes;
    }

    /**
     * Returns the weight of a field argument: {@code @cost} on the argument, else the weight of its
     * named input type (see {@link #inputTypeWeight(String)}).
     *
     * @param parentType object or interface type declaring the field
     * @param fieldName field name
     * @param argumentName argument name
     * @return the weight
     * @throws IllegalArgumentException if the argument is not in the model
     */
    public double argumentWeight(String parentType, String fieldName, String argumentName) {
        return require(argumentWeights, coordinate(parentType, fieldName) + "(" + argumentName + ":)", "argument");
    }

    /**
     * Returns the weight of an input object field: {@code @cost} on the input field, else the weight
     * of its named input type (see {@link #inputTypeWeight(String)}).
     *
     * @param inputType input object type
     * @param fieldName input field name
     * @return the weight
     * @throws IllegalArgumentException if the input field is not in the model
     */
    public double inputFieldWeight(String inputType, String fieldName) {
        return require(inputFieldWeights, coordinate(inputType, fieldName), "input field");
    }

    /**
     * Returns the default weight of a value of an input type: for a scalar or enum type, the override
     * {@code "Type"}, else {@code @cost} on the type, else 0; for an input object type, 1 (§6.6).
     *
     * @param typeName scalar, enum or input object type name
     * @return the weight
     * @throws IllegalArgumentException if the type is not an input type of the schema
     */
    public double inputTypeWeight(String typeName) {
        return require(inputTypeWeights, typeName, "input type");
    }

    static String coordinate(String type, String field) {
        return type + "." + field;
    }

    private static <V> V require(Map<String, V> map, String key, String kind) {
        @Nullable V value = map.get(key);
        if (value == null) {
            throw new IllegalArgumentException("Unknown " + kind + " " + key);
        }
        return value;
    }
}
