package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLDirectiveContainer;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLFieldsContainer;
import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import graphql.schema.GraphQLInterfaceType;
import graphql.schema.GraphQLNamedType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Checks a schema's {@code @cost} / {@code @listSize} usage (CLAUDE.md §9 Phase 1).
 *
 * <p>Errors: {@link #INVALID_SLICING_ARGUMENT}, {@link #INVALID_SIZED_FIELD},
 * {@link #LIST_SIZE_ON_NON_LIST}, {@link #ASSUMED_SIZE_WITH_SLICING_ARGUMENTS},
 * {@link #INVALID_WEIGHT}, {@link #UNKNOWN_WEIGHT_OVERRIDE}. Warnings: {@link #UNSIZED_LIST},
 * {@link #INTERFACE_FIELD_COST}, {@link #NEGATIVE_WEIGHT}, {@link #CONNECTION_WITHOUT_SIZED_FIELDS},
 * {@link #CONFLICTING_INTERFACE_LIST_SIZE}.
 * Info: {@link #PRICED_COORDINATES}.
 *
 * <p>Findings are ordered by severity (errors first), then by discovery order.
 */
public final class SchemaCostLinter {

    /** ERROR: a {@code slicingArguments} path names an unknown argument, or one that is not an {@code Int} or a list. */
    public static final String INVALID_SLICING_ARGUMENT = "invalid-slicing-argument";

    /** ERROR: a {@code sizedFields} entry names an unknown child field, or one that is not a list. */
    public static final String INVALID_SIZED_FIELD = "invalid-sized-field";

    /** ERROR: {@code @listSize} on a non-list field without {@code sizedFields}. */
    public static final String LIST_SIZE_ON_NON_LIST = "list-size-on-non-list";

    /**
     * ERROR: {@code assumedSize} combined with {@code slicingArguments} where a slicing argument has a
     * default value or {@code requireOneSlicingArgument} is true (IBM rule).
     */
    public static final String ASSUMED_SIZE_WITH_SLICING_ARGUMENTS = "assumed-size-with-slicing-arguments";

    /** ERROR: a {@code @cost} weight is not numeric. */
    public static final String INVALID_WEIGHT = "invalid-weight";

    /** ERROR: a configured weight override names no overridable coordinate. */
    public static final String UNKNOWN_WEIGHT_OVERRIDE = "unknown-weight-override";

    /**
     * WARN: a list field whose items can cost something has no size information (own or inherited
     * from an interface) and falls back to the default list size. Not reported: children covered by a
     * parent's {@code sizedFields}, and lists whose item weight is 0 (scalar/enum items without a
     * weight), since their size cannot change the cost.
     */
    public static final String UNSIZED_LIST = "unsized-list";

    /** WARN: {@code @cost} on an interface field, which is ignored. */
    public static final String INTERFACE_FIELD_COST = "interface-field-cost";

    /** WARN: a negative weight ({@code @cost} or override). */
    public static final String NEGATIVE_WEIGHT = "negative-weight";

    /** WARN: a field returns a {@code *Connection} type without {@code @listSize(sizedFields: ...)}. */
    public static final String CONNECTION_WITHOUT_SIZED_FIELDS = "connection-without-sized-fields";

    /**
     * WARN: two or more interfaces implemented by an object type declare different {@code @listSize}
     * for the same field; the object field's own one, else the first interface's, applies.
     */
    public static final String CONFLICTING_INTERFACE_LIST_SIZE = "conflicting-interface-list-size";

    /** INFO: number of schema coordinates carrying {@code @cost}, {@code @listSize} or an override. */
    public static final String PRICED_COORDINATES = "priced-coordinates";

    private SchemaCostLinter() {}

    /**
     * Lints a schema without weight overrides.
     *
     * @param schema the schema
     * @return the findings, errors first
     */
    public static List<LintFinding> lint(GraphQLSchema schema) {
        return lint(schema, WeightOverrides.none());
    }

    /**
     * Lints a schema and the configured weight overrides.
     *
     * @param schema the schema
     * @param overrides configured weights
     * @return the findings, errors first
     */
    public static List<LintFinding> lint(GraphQLSchema schema, WeightOverrides overrides) {
        Run run = new Run(schema, overrides);
        run.lintTypes();
        run.lintOverrides(overrides);
        run.priced.addAll(overrides.asMap().keySet());
        run.add(
                LintSeverity.INFO,
                PRICED_COORDINATES,
                null,
                run.priced.size() + " schema coordinates priced (@cost: " + run.costCount + ", @listSize: "
                        + run.listSizeCount + ", weight overrides: "
                        + overrides.asMap().size() + ")");
        List<LintFinding> sorted = new ArrayList<>(run.findings);
        sorted.sort((a, b) -> a.severity().compareTo(b.severity()));
        return List.copyOf(sorted);
    }

    /** State of one lint run. */
    private static final class Run {
        private final GraphQLSchema schema;
        private final WeightOverrides overrides;
        private final List<LintFinding> findings = new ArrayList<>();
        private final Set<String> priced = new LinkedHashSet<>();
        private final Set<String> coveredBySizedFields = new HashSet<>();
        private int costCount;
        private int listSizeCount;

        Run(GraphQLSchema schema, WeightOverrides overrides) {
            this.schema = schema;
            this.overrides = overrides;
        }

        void add(LintSeverity severity, String code, @Nullable String coordinate, String message) {
            findings.add(new LintFinding(severity, code, coordinate, message));
        }

        void lintTypes() {
            List<GraphQLNamedType> types = new ArrayList<>();
            for (GraphQLNamedType type : schema.getAllTypesAsList()) {
                if (!CostModelFactory.isIntrospection(type.getName())) {
                    types.add(type);
                }
            }
            for (GraphQLNamedType type : types) {
                if (type instanceof GraphQLFieldsContainer container) {
                    collectSizedFieldCoverage(container);
                }
            }
            for (GraphQLNamedType type : types) {
                if (type instanceof GraphQLObjectType
                        || type instanceof GraphQLScalarType
                        || type instanceof GraphQLEnumType) {
                    checkCost((GraphQLDirectiveContainer) type, type.getName());
                }
                if (type instanceof GraphQLInputObjectType input) {
                    for (GraphQLInputObjectField field : input.getFieldDefinitions()) {
                        checkCost(field, CostModel.coordinate(input.getName(), field.getName()));
                    }
                }
                if (type instanceof GraphQLFieldsContainer container) {
                    for (GraphQLFieldDefinition field : container.getFieldDefinitions()) {
                        if (!CostModelFactory.isIntrospection(field.getName())) {
                            lintField(container, field);
                        }
                    }
                }
            }
        }

        void lintOverrides(WeightOverrides overrides) {
            for (String key : overrides.unknownCoordinates(schema)) {
                add(
                        LintSeverity.ERROR,
                        UNKNOWN_WEIGHT_OVERRIDE,
                        key,
                        "Weight override " + key + " does not name a field of an object type or an object, scalar"
                                + " or enum type");
            }
            for (Map.Entry<String, Double> entry : overrides.asMap().entrySet()) {
                if (entry.getValue() < 0) {
                    add(
                            LintSeverity.WARN,
                            NEGATIVE_WEIGHT,
                            entry.getKey(),
                            "Negative weight override " + entry.getValue() + " on " + entry.getKey());
                }
            }
        }

        /** Records {@code R.child} for every {@code @listSize(sizedFields: [child])} on a field returning R. */
        private void collectSizedFieldCoverage(GraphQLFieldsContainer container) {
            for (GraphQLFieldDefinition field : container.getFieldDefinitions()) {
                ListSizeSpec spec = DirectiveValues.effectiveListSize(container, field);
                if (spec == null || spec.sizedFields().isEmpty()) {
                    continue;
                }
                GraphQLNamedType returned = GraphQLTypeUtil.unwrapAll(field.getType());
                List<String> owners = new ArrayList<>(List.of(returned.getName()));
                if (returned instanceof GraphQLInterfaceType iface) {
                    schema.getImplementations(iface).forEach(object -> owners.add(object.getName()));
                }
                for (String owner : owners) {
                    for (String child : spec.sizedFields()) {
                        coveredBySizedFields.add(CostModel.coordinate(owner, child));
                    }
                }
            }
        }

        private void lintField(GraphQLFieldsContainer container, GraphQLFieldDefinition field) {
            String coordinate = CostModel.coordinate(container.getName(), field.getName());
            boolean isInterface = container instanceof GraphQLInterfaceType;

            Double weight = checkCost(field, coordinate);
            if (isInterface && field.getAppliedDirective(QlyroDirectives.COST) != null) {
                add(
                        LintSeverity.WARN,
                        INTERFACE_FIELD_COST,
                        coordinate,
                        "@cost on interface field " + coordinate + " is ignored; put it on the implementing"
                                + " types' fields" + (weight == null ? "" : " (weight " + format(weight) + ")"));
            }
            for (GraphQLArgument argument : field.getArguments()) {
                checkCost(argument, coordinate + "(" + argument.getName() + ":)");
            }

            boolean isList = GraphQLTypeUtil.isList(GraphQLTypeUtil.unwrapNonNull(field.getType()));
            ListSizeSpec spec = DirectiveValues.listSize(field);
            if (spec != null) {
                listSizeCount++;
                priced.add(coordinate);
                lintListSize(field, coordinate, spec, isList);
            }
            if (isInterface) {
                return; // sizing warnings are reported on the implementing object types
            }
            checkInterfaceListSizes((GraphQLObjectType) container, field, coordinate, spec);
            spec = DirectiveValues.effectiveListSize(container, field);
            if (isList
                    && (spec == null || !spec.hasSizeInformation())
                    && !coveredBySizedFields.contains(coordinate)
                    && itemCostCanBeNonZero(field, coordinate)) {
                add(
                        LintSeverity.WARN,
                        UNSIZED_LIST,
                        coordinate,
                        "List field " + coordinate + " has no @listSize(assumedSize or slicingArguments); the"
                                + " default list size is used");
            }
            String returned = GraphQLTypeUtil.unwrapAll(field.getType()).getName();
            if (returned.endsWith("Connection")
                    && (spec == null || spec.sizedFields().isEmpty())) {
                add(
                        LintSeverity.WARN,
                        CONNECTION_WITHOUT_SIZED_FIELDS,
                        coordinate,
                        coordinate + " returns connection type " + returned
                                + " without @listSize(sizedFields: [...]); its edges fall back to the default list size");
            }
        }

        private void lintListSize(GraphQLFieldDefinition field, String coordinate, ListSizeSpec spec, boolean isList) {
            if (!isList && spec.sizedFields().isEmpty()) {
                add(
                        LintSeverity.ERROR,
                        LIST_SIZE_ON_NON_LIST,
                        coordinate,
                        "@listSize on " + coordinate + ", which is not a list, requires sizedFields");
            }
            boolean anySlicingDefault = false;
            for (String path : spec.slicingArguments()) {
                SlicingPath resolved = resolveSlicingPath(field, path);
                anySlicingDefault |= resolved.hasDefault();
                if (resolved.problem() != null) {
                    add(
                            LintSeverity.ERROR,
                            INVALID_SLICING_ARGUMENT,
                            coordinate,
                            "Slicing argument \"" + path + "\" of " + coordinate + " " + resolved.problem());
                }
            }
            if (spec.assumedSize() != null
                    && !spec.slicingArguments().isEmpty()
                    && (spec.requireOneSlicingArgument() || anySlicingDefault)) {
                add(
                        LintSeverity.ERROR,
                        ASSUMED_SIZE_WITH_SLICING_ARGUMENTS,
                        coordinate,
                        "@listSize on " + coordinate + " sets assumedSize together with slicingArguments, but "
                                + (anySlicingDefault
                                        ? "a slicing argument has a default value"
                                        : "requireOneSlicingArgument is true")
                                + ", so assumedSize can never apply");
            }
            GraphQLNamedType returned = GraphQLTypeUtil.unwrapAll(field.getType());
            for (String child : spec.sizedFields()) {
                String problem;
                if (!(returned instanceof GraphQLFieldsContainer container)) {
                    problem = "but " + returned.getName() + " has no fields";
                } else {
                    GraphQLFieldDefinition childField = container.getFieldDefinition(child);
                    if (childField == null) {
                        problem = "but " + returned.getName() + " has no such field";
                    } else if (!GraphQLTypeUtil.isList(GraphQLTypeUtil.unwrapNonNull(childField.getType()))) {
                        problem = "but " + CostModel.coordinate(returned.getName(), child) + " is not a list";
                    } else {
                        continue;
                    }
                }
                add(
                        LintSeverity.ERROR,
                        INVALID_SIZED_FIELD,
                        coordinate,
                        "Sized field \"" + child + "\" of " + coordinate + " is invalid: " + problem);
            }
        }

        private void checkInterfaceListSizes(
                GraphQLObjectType object, GraphQLFieldDefinition field, String coordinate, @Nullable ListSizeSpec own) {
            Map<String, ListSizeSpec> declared = DirectiveValues.interfaceListSizes(object, field.getName());
            if (new HashSet<>(declared.values()).size() < 2) {
                return;
            }
            String used = own != null
                    ? "the field's own @listSize applies"
                    : "the @listSize of " + declared.keySet().iterator().next() + " applies";
            add(
                    LintSeverity.WARN,
                    CONFLICTING_INTERFACE_LIST_SIZE,
                    coordinate,
                    "Interfaces " + String.join(", ", declared.keySet()) + " implemented by " + object.getName()
                            + " declare different @listSize for field " + field.getName() + "; " + used);
        }

        /**
         * Whether one item of the list can cost something: objects, interfaces and unions always can;
         * scalars and enums only with a non-zero weight (field override or {@code @cost}, else type
         * override or {@code @cost} on the type). Invalid weights count as 0 (already an ERROR).
         */
        private boolean itemCostCanBeNonZero(GraphQLFieldDefinition field, String coordinate) {
            GraphQLNamedType item = GraphQLTypeUtil.unwrapAll(field.getType());
            if (!(item instanceof GraphQLScalarType) && !(item instanceof GraphQLEnumType)) {
                return true;
            }
            Double fieldWeight = overrideOrCost(coordinate, field);
            double weight = fieldWeight != null
                    ? fieldWeight
                    : orZero(overrideOrCost(item.getName(), (GraphQLDirectiveContainer) item));
            return weight != 0;
        }

        private @Nullable Double overrideOrCost(String coordinate, GraphQLDirectiveContainer element) {
            OptionalDouble override = overrides.find(coordinate);
            if (override.isPresent()) {
                return override.getAsDouble();
            }
            try {
                return DirectiveValues.costWeight(element, coordinate);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        /** Returns the weight, or {@code null} if absent or invalid (an ERROR is then recorded). */
        private @Nullable Double checkCost(GraphQLDirectiveContainer element, String coordinate) {
            if (element.getAppliedDirective(QlyroDirectives.COST) == null) {
                return null;
            }
            costCount++;
            priced.add(coordinate);
            Double weight;
            try {
                weight = DirectiveValues.costWeight(element, coordinate);
            } catch (IllegalArgumentException e) {
                add(LintSeverity.ERROR, INVALID_WEIGHT, coordinate, String.valueOf(e.getMessage()));
                return null;
            }
            if (weight != null && weight < 0) {
                add(
                        LintSeverity.WARN,
                        NEGATIVE_WEIGHT,
                        coordinate,
                        "Negative @cost weight " + format(weight) + " on " + coordinate);
            }
            return weight;
        }
    }

    /** Result of resolving a slicing path such as {@code "page.first"}. */
    private record SlicingPath(@Nullable String problem, boolean hasDefault) {}

    private static SlicingPath resolveSlicingPath(GraphQLFieldDefinition field, String path) {
        String[] segments = path.split("\\.", -1);
        GraphQLArgument argument = field.getArgument(segments[0]);
        if (argument == null) {
            return new SlicingPath("is not an argument of the field", false);
        }
        boolean hasDefault = argument.hasSetDefaultValue();
        GraphQLInputType type = argument.getType();
        for (int i = 1; i < segments.length; i++) {
            GraphQLType unwrapped = GraphQLTypeUtil.unwrapNonNull(type);
            if (!(unwrapped instanceof GraphQLInputObjectType input)) {
                return new SlicingPath(
                        "cannot select \"" + segments[i] + "\": " + GraphQLTypeUtil.simplePrint(type)
                                + " is not an input object",
                        hasDefault);
            }
            GraphQLInputObjectField inputField = input.getField(segments[i]);
            if (inputField == null) {
                return new SlicingPath("names unknown input field " + input.getName() + "." + segments[i], hasDefault);
            }
            hasDefault |= inputField.hasSetDefaultValue();
            type = inputField.getType();
        }
        GraphQLType leaf = GraphQLTypeUtil.unwrapNonNull(type);
        boolean usable = GraphQLTypeUtil.isList(leaf)
                || (leaf instanceof GraphQLScalarType scalar && "Int".equals(scalar.getName()));
        return new SlicingPath(
                usable ? null : "has type " + GraphQLTypeUtil.simplePrint(type) + "; expected Int or a list",
                hasDefault);
    }

    private static double orZero(@Nullable Double weight) {
        return weight == null ? 0 : weight;
    }

    private static String format(double weight) {
        return weight == Math.rint(weight) && Math.abs(weight) < 1e15
                ? Long.toString((long) weight)
                : Double.toString(weight);
    }
}
