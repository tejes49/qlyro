package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLAppliedDirective;
import graphql.schema.GraphQLAppliedDirectiveArgument;
import graphql.schema.GraphQLDirectiveContainer;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLFieldsContainer;
import graphql.schema.GraphQLInterfaceType;
import graphql.schema.GraphQLNamedOutputType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.InputValueWithState;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Reads applied {@code @cost} / {@code @listSize} directives. Same behaviour on graphql-java 25 and 26. */
final class DirectiveValues {

    private DirectiveValues() {}

    /**
     * Returns the {@code @cost} weight of an element, or {@code null} if it has no {@code @cost}.
     * Uses the raw argument value: a literal ({@code IntValue}, {@code StringValue}, ...) for SDL
     * schemas, a Java value for programmatic ones.
     *
     * @throws IllegalArgumentException if the weight is not numeric (message names the coordinate)
     */
    static @Nullable Double costWeight(GraphQLDirectiveContainer element, String coordinate) {
        GraphQLAppliedDirective cost = element.getAppliedDirective(QlyroDirectives.COST);
        if (cost == null) {
            return null;
        }
        GraphQLAppliedDirectiveArgument weight = cost.getArgument(QlyroDirectives.WEIGHT);
        Object raw = null;
        if (weight != null) {
            InputValueWithState state = weight.getArgumentValue();
            raw = state.isNotSet() ? null : state.getValue();
        }
        return WeightParser.parse(raw, coordinate);
    }

    /** Returns the {@code @listSize} of a field, or {@code null} if it has none. */
    static @Nullable ListSizeSpec listSize(GraphQLFieldDefinition field) {
        GraphQLAppliedDirective listSize = field.getAppliedDirective(QlyroDirectives.LIST_SIZE);
        if (listSize == null) {
            return null;
        }
        Object assumed = value(listSize, QlyroDirectives.ASSUMED_SIZE);
        Object requireOne = value(listSize, QlyroDirectives.REQUIRE_ONE_SLICING_ARGUMENT);
        return new ListSizeSpec(
                assumed instanceof Number n ? Integer.valueOf(n.intValue()) : null,
                strings(value(listSize, QlyroDirectives.SLICING_ARGUMENTS)),
                strings(value(listSize, QlyroDirectives.SIZED_FIELDS)),
                !(requireOne instanceof Boolean b) || b);
    }

    /**
     * Returns the {@code @listSize} that applies to a field (§6.4): its own; for a field of an object
     * type without one, that of the same field on the first interface (in {@code implements} order)
     * declaring one; otherwise {@code null}.
     */
    static @Nullable ListSizeSpec effectiveListSize(GraphQLFieldsContainer container, GraphQLFieldDefinition field) {
        ListSizeSpec own = listSize(field);
        if (own != null || !(container instanceof GraphQLObjectType object)) {
            return own;
        }
        Map<String, ListSizeSpec> inherited = interfaceListSizes(object, field.getName());
        return inherited.isEmpty() ? null : inherited.values().iterator().next();
    }

    /**
     * Returns the {@code @listSize} declared on field {@code fieldName} by each interface the object
     * type implements, keyed by interface name, in {@code implements} order (graphql-java 25 and 26
     * keep declaration order).
     */
    static Map<String, ListSizeSpec> interfaceListSizes(GraphQLObjectType object, String fieldName) {
        Map<String, ListSizeSpec> specs = new LinkedHashMap<>();
        for (GraphQLNamedOutputType type : object.getInterfaces()) {
            if (type instanceof GraphQLInterfaceType iface) {
                GraphQLFieldDefinition field = iface.getFieldDefinition(fieldName);
                ListSizeSpec spec = field == null ? null : listSize(field);
                if (spec != null) {
                    specs.put(iface.getName(), spec);
                }
            }
        }
        return specs;
    }

    private static @Nullable Object value(GraphQLAppliedDirective directive, String name) {
        GraphQLAppliedDirectiveArgument argument = directive.getArgument(name);
        return argument == null ? null : argument.getValue();
    }

    private static List<String> strings(@Nullable Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                if (item != null) {
                    result.add(item.toString());
                }
            }
        } else if (value != null) {
            result.add(value.toString());
        }
        return result;
    }
}
