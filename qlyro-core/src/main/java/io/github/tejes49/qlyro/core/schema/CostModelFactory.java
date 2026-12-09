package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLDirectiveContainer;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLFieldsContainer;
import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInterfaceType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import graphql.schema.GraphQLUnionType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import org.jspecify.annotations.Nullable;

/**
 * Builds a {@link CostModel} from a {@code GraphQLSchema} (CLAUDE.md §6.3, §6.6).
 *
 * <p>Field weight {@code w(f, C)}, first match wins:
 *
 * <ol>
 *   <li>override {@code "Type.field"};
 *   <li>{@code @cost} on the field definition (ignored on interface fields);
 *   <li>override {@code "C"}, then {@code @cost} on type {@code C};
 *   <li>1 if {@code C} is an object type, 0 if a scalar or enum.
 * </ol>
 *
 * <p>Argument and input-field weight (§6.6): {@code @cost} on the argument or input field, else
 * override {@code "T"} for its named scalar/enum type {@code T}, else {@code @cost} on {@code T},
 * else 0 (scalar/enum) or 1 (input object).
 *
 * <p>{@code @listSize} of an object-type field (§6.4): its own, else that of the same field on the
 * first implemented interface (in {@code implements} order) declaring one.
 *
 * <p>Interface and union return types are expanded to their possible object types. Introspection
 * types are skipped.
 */
public final class CostModelFactory {

    private CostModelFactory() {}

    /**
     * Builds the model with no weight overrides.
     *
     * @param schema the schema
     * @return the model
     * @throws IllegalArgumentException if a {@code @cost} weight is not numeric
     */
    public static CostModel from(GraphQLSchema schema) {
        return from(schema, WeightOverrides.none());
    }

    /**
     * Builds the model.
     *
     * @param schema the schema
     * @param overrides configured weights, taking precedence over {@code @cost}
     * @return the model
     * @throws IllegalArgumentException if an override names an unknown coordinate (all such keys are
     *     listed) or a {@code @cost} weight is not numeric (the coordinate is named)
     */
    public static CostModel from(GraphQLSchema schema, WeightOverrides overrides) {
        List<String> unknown = overrides.unknownCoordinates(schema);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown weight override coordinate(s): "
                    + String.join(", ", unknown)
                    + ". Use \"Type.field\" for a field of an object type, or \"Type\" for an object, scalar"
                    + " or enum type.");
        }

        Map<String, Double> typeWeights = new LinkedHashMap<>();
        Map<String, Double> inputTypeWeights = new LinkedHashMap<>();
        List<GraphQLFieldsContainer> containers = new ArrayList<>();
        List<GraphQLInputObjectType> inputObjects = new ArrayList<>();

        for (GraphQLNamedType type : schema.getAllTypesAsList()) {
            String name = type.getName();
            if (isIntrospection(name)) {
                continue;
            }
            if (type instanceof GraphQLObjectType
                    || type instanceof GraphQLScalarType
                    || type instanceof GraphQLEnumType) {
                @Nullable Double own = DirectiveValues.costWeight((GraphQLDirectiveContainer) type, name);
                double fallback = type instanceof GraphQLObjectType ? 1 : 0;
                OptionalDouble override = overrides.find(name);
                typeWeights.put(name, override.isPresent() ? override.getAsDouble() : own != null ? own : fallback);
                if (!(type instanceof GraphQLObjectType)) {
                    inputTypeWeights.put(name, typeWeights.get(name)); // override, else @cost, else 0
                }
            } else if (type instanceof GraphQLInputObjectType input) {
                inputTypeWeights.put(name, 1.0);
                inputObjects.add(input);
            }
            if (type instanceof GraphQLObjectType || type instanceof GraphQLInterfaceType) {
                containers.add((GraphQLFieldsContainer) type);
            }
        }

        Map<String, Double> inputFieldWeights = new LinkedHashMap<>();
        for (GraphQLInputObjectType input : inputObjects) {
            for (GraphQLInputObjectField field : input.getFieldDefinitions()) {
                String coordinate = CostModel.coordinate(input.getName(), field.getName());
                @Nullable Double own = DirectiveValues.costWeight(field, coordinate);
                inputFieldWeights.put(coordinate, own != null ? own : inputWeight(field.getType(), inputTypeWeights));
            }
        }

        Map<String, Map<String, Double>> fieldWeights = new LinkedHashMap<>();
        Map<String, ListSizeSpec> listSizes = new LinkedHashMap<>();
        Map<String, Double> argumentWeights = new LinkedHashMap<>();
        for (GraphQLFieldsContainer container : containers) {
            boolean isInterface = container instanceof GraphQLInterfaceType;
            for (GraphQLFieldDefinition field : container.getFieldDefinitions()) {
                if (isIntrospection(field.getName())) {
                    continue;
                }
                String coordinate = CostModel.coordinate(container.getName(), field.getName());
                @Nullable Double own = isInterface ? null : fieldOwnWeight(field, coordinate, overrides);
                Map<String, Double> byConcreteType = new LinkedHashMap<>();
                for (String concrete : concreteTypeNames(schema, field.getType())) {
                    byConcreteType.put(concrete, own != null ? own : typeWeights.getOrDefault(concrete, 0.0));
                }
                fieldWeights.put(coordinate, byConcreteType);

                @Nullable ListSizeSpec listSize = DirectiveValues.effectiveListSize(container, field);
                if (listSize != null) {
                    listSizes.put(coordinate, listSize);
                }
                for (GraphQLArgument argument : field.getArguments()) {
                    String argCoordinate = coordinate + "(" + argument.getName() + ":)";
                    @Nullable Double argOwn = DirectiveValues.costWeight(argument, argCoordinate);
                    argumentWeights.put(
                            argCoordinate, argOwn != null ? argOwn : inputWeight(argument.getType(), inputTypeWeights));
                }
            }
        }
        return new CostModel(
                schema, fieldWeights, typeWeights, listSizes, argumentWeights, inputFieldWeights, inputTypeWeights);
    }

    private static @Nullable Double fieldOwnWeight(
            GraphQLFieldDefinition field, String coordinate, WeightOverrides overrides) {
        OptionalDouble override = overrides.find(coordinate);
        if (override.isPresent()) {
            return override.getAsDouble();
        }
        return DirectiveValues.costWeight(field, coordinate);
    }

    private static double inputWeight(GraphQLType type, Map<String, Double> inputTypeWeights) {
        return inputTypeWeights.getOrDefault(GraphQLTypeUtil.unwrapAll(type).getName(), 0.0);
    }

    /** The concrete types a field's unwrapped return type can resolve to (§6.3). */
    static List<String> concreteTypeNames(GraphQLSchema schema, GraphQLType returnType) {
        GraphQLNamedType named = GraphQLTypeUtil.unwrapAll(returnType);
        List<String> names = new ArrayList<>();
        if (named instanceof GraphQLInterfaceType iface) {
            schema.getImplementations(iface).forEach(object -> names.add(object.getName()));
        } else if (named instanceof GraphQLUnionType union) {
            union.getTypes().forEach(member -> names.add(member.getName()));
        } else {
            names.add(named.getName());
        }
        return names;
    }

    static boolean isIntrospection(String name) {
        return name.startsWith("__");
    }
}
