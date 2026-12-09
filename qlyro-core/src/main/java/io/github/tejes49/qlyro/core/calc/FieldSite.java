package io.github.tejes49.qlyro.core.calc;

import graphql.normalized.ExecutableNormalizedField;
import graphql.schema.GraphQLFieldDefinition;
import io.github.tejes49.qlyro.core.schema.ListSizeSpec;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A normalized field resolved on one concrete parent type, with everything the walk needs.
 *
 * @param field the normalized field
 * @param parentType concrete (object) type the field is selected on
 * @param definition the field definition on that type
 * @param coordinate {@code parentType.fieldName}
 * @param listDepth number of list wrappers of the field type (0 = not a list)
 * @param listSize effective {@code @listSize}, or {@code null}
 * @param weights {@code w(f, C)} for every concrete type {@code C} the field can produce
 * @param typenameKey result key of a {@code __typename} selected under the field, or {@code null}
 */
record FieldSite(
        ExecutableNormalizedField field,
        String parentType,
        GraphQLFieldDefinition definition,
        String coordinate,
        int listDepth,
        @Nullable ListSizeSpec listSize,
        Map<String, Double> weights,
        @Nullable String typenameKey) {}
