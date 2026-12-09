package io.github.tejes49.qlyro.core.calc;

import graphql.language.ArrayValue;
import graphql.language.NullValue;
import graphql.language.ObjectField;
import graphql.language.ObjectValue;
import graphql.normalized.ExecutableNormalizedField;
import graphql.normalized.NormalizedInputValue;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.schema.CostModel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Argument cost {@code a(f)} (CLAUDE.md §6.6): the sum over arguments explicitly supplied with a
 * non-null value. Supplied arguments are graphql-java's normalized arguments, which exclude omitted
 * arguments, arguments whose variable was not provided, and input-field defaults.
 */
final class ArgumentCost {

    private final CostModel model;
    private final CostModelKind kind;

    ArgumentCost(CostModel model, CostModelKind kind) {
        this.model = model;
        this.kind = kind;
    }

    double of(ExecutableNormalizedField field, GraphQLFieldDefinition definition, String parentType) {
        double total = 0;
        for (Map.Entry<String, NormalizedInputValue> entry :
                field.getNormalizedArguments().entrySet()) {
            GraphQLArgument argument = definition.getArgument(entry.getKey());
            if (argument == null) {
                continue;
            }
            double weight = model.argumentWeight(parentType, definition.getName(), argument.getName());
            total += value(entry.getValue(), weight, argument.getType());
        }
        return total;
    }

    /** {@code v(value)} for a value of {@code type} whose own weight is {@code weight}. */
    private double value(@Nullable Object raw, double weight, GraphQLInputType type) {
        Object value = unwrap(raw);
        if (value == null) {
            return 0;
        }
        GraphQLType unwrapped = GraphQLTypeUtil.unwrapNonNull(type);
        if (unwrapped instanceof GraphQLList list) {
            GraphQLInputType itemType = (GraphQLInputType) list.getWrappedType();
            double itemWeight = kind == CostModelKind.FEDERATION
                    ? weight // federation: every item at the list's weight
                    : model.inputTypeWeight(GraphQLTypeUtil.unwrapAll(itemType).getName()); // IBM: own default
            double total = weight; // the list's weight, once
            for (Object item : items(value)) {
                total += value(item, itemWeight, itemType);
            }
            return total;
        }
        if (unwrapped instanceof GraphQLInputObjectType inputObject) {
            double total = weight;
            for (Map.Entry<String, Object> entry : fields(value).entrySet()) {
                GraphQLInputObjectField inputField = inputObject.getField(entry.getKey());
                if (inputField != null) {
                    total += value(
                            entry.getValue(),
                            model.inputFieldWeight(inputObject.getName(), inputField.getName()),
                            inputField.getType());
                }
            }
            return total;
        }
        return weight; // scalar or enum
    }

    private static @Nullable Object unwrap(@Nullable Object value) {
        Object current = value;
        while (current instanceof NormalizedInputValue normalized) {
            current = normalized.getValue();
        }
        return current instanceof NullValue ? null : current;
    }

    /** List items; a single value supplied for a list type counts as a one-item list (input coercion). */
    private static List<?> items(Object value) {
        if (value instanceof List<?> list) {
            return list;
        }
        if (value instanceof ArrayValue array) {
            return array.getValues();
        }
        return List.of(value);
    }

    private static Map<String, Object> fields(Object value) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, fieldValue) -> fields.put(String.valueOf(key), fieldValue));
        } else if (value instanceof ObjectValue object) {
            for (ObjectField field : object.getObjectFields()) {
                fields.put(field.getName(), field.getValue());
            }
        }
        return fields;
    }
}
