package io.github.tejes49.qlyro.core.calc;

import graphql.normalized.ExecutableNormalizedField;
import graphql.normalized.ExecutableNormalizedOperation;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.CostModel;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * Prices a normalized operation (CLAUDE.md §6.4–§6.9).
 *
 * <p>{@link #estimate} uses argument values and assumed sizes; {@link #actual} uses the same formula
 * with sizes from the response data. Both run one recursive walk, differing only in where sizes come
 * from. The model ({@code config.costModel()}) decides where {@code n(f)} multiplies:
 *
 * <pre>
 * federation: cost(f) = max(0, a(f) + n(f) × max over C [ w(f, C) + children(f, C) ])
 * IBM:        cost(f) = max(0, wf(f) + a(f)) + n(f) × max over C children(f, C)
 * operation:  cost(O) = base(O) + Σ cost(root field)
 * </pre>
 *
 * <p>Fields whose name starts with {@code __} cost 0 and are not traversed. The calculator does not
 * special-case subscriptions; callers skip {@link #actual} for them (§6.8).
 */
public final class CostCalculator {

    private CostCalculator() {}

    /**
     * Estimates the cost of an operation before execution.
     *
     * @param operation the normalized operation (see {@link NormalizedOperations})
     * @param model the schema's cost model
     * @param config cost model kind, list sizes and base costs
     * @return the estimated cost and any slicing violations
     */
    public static CostResult estimate(ExecutableNormalizedOperation operation, CostModel model, QlyroConfig config) {
        return estimate(operation, model, config, false);
    }

    /**
     * Estimates the cost of an operation before execution.
     *
     * @param operation the normalized operation
     * @param model the schema's cost model
     * @param config cost model kind, list sizes and base costs
     * @param withBreakdown whether to include a {@link CostBreakdown}
     * @return the estimated cost and any slicing violations
     */
    public static CostResult estimate(
            ExecutableNormalizedOperation operation, CostModel model, QlyroConfig config, boolean withBreakdown) {
        EstimatedSizes sizes = new EstimatedSizes(config);
        Walk walk = new Walk(model, config, sizes, withBreakdown);
        double total = walk.operation(operation);
        return new CostResult(total, sizes.violations(), walk.breakdown());
    }

    /**
     * Computes the actual cost of an executed operation from its response data.
     *
     * @param operation the normalized operation that was executed
     * @param model the schema's cost model
     * @param config cost model kind and base costs
     * @param data the response's {@code data} ({@code Map} of result keys); {@code null} if none
     * @return the actual cost; only the base cost when there is no data
     */
    public static CostResult actual(
            ExecutableNormalizedOperation operation, CostModel model, QlyroConfig config, @Nullable Object data) {
        return actual(operation, model, config, data, false);
    }

    /**
     * Computes the actual cost of an executed operation from its response data.
     *
     * @param operation the normalized operation that was executed
     * @param model the schema's cost model
     * @param config cost model kind and base costs
     * @param data the response's {@code data}; {@code null} if none
     * @param withBreakdown whether to include a {@link CostBreakdown}
     * @return the actual cost; only the base cost when there is no data
     */
    public static CostResult actual(
            ExecutableNormalizedOperation operation,
            CostModel model,
            QlyroConfig config,
            @Nullable Object data,
            boolean withBreakdown) {
        return actual(operation, model, config, data, withBreakdown, null);
    }

    /**
     * Computes the actual cost of an executed operation from its response data, reporting every list
     * length found to an observer (calibration, §9 Phase 6). Without an observer this is exactly
     * {@link #actual(ExecutableNormalizedOperation, CostModel, QlyroConfig, Object, boolean)}.
     *
     * @param operation the normalized operation that was executed
     * @param model the schema's cost model
     * @param config cost model kind and base costs
     * @param data the response's {@code data}; {@code null} if none
     * @param withBreakdown whether to include a {@link CostBreakdown}
     * @param observer receives observed list lengths; {@code null} for none
     * @return the actual cost; only the base cost when there is no data
     */
    public static CostResult actual(
            ExecutableNormalizedOperation operation,
            CostModel model,
            QlyroConfig config,
            @Nullable Object data,
            boolean withBreakdown,
            @Nullable ListSizeObserver observer) {
        double base = config.baseCost(operation.getOperation());
        if (!(data instanceof Map<?, ?>)) {
            return new CostResult(base, List.of(), withBreakdown ? new CostBreakdown(Map.of()) : null);
        }
        Walk walk = new Walk(model, config, new ActualSizes(data), withBreakdown);
        if (observer != null) {
            walk.probe = new SizeProbe(observer, config);
        }
        return new CostResult(walk.operation(operation), List.of(), walk.breakdown());
    }

    /** One pricing pass. */
    private static final class Walk {
        private final CostModel model;
        private final GraphQLSchema schema;
        private final QlyroConfig config;
        private final SizeSource sizes;
        private final ArgumentCost arguments;
        private final boolean federation;
        private final @Nullable Tally tally;
        private final Map<ExecutableNormalizedField, Map<String, FieldSite>> sites = new IdentityHashMap<>();
        private final Map<FieldSite, Double> argumentCosts = new IdentityHashMap<>();
        private @Nullable SizeProbe probe;

        Walk(CostModel model, QlyroConfig config, SizeSource sizes, boolean withBreakdown) {
            this.model = model;
            this.schema = model.schema();
            this.config = config;
            this.sizes = sizes;
            this.arguments = new ArgumentCost(model, config.costModel());
            this.federation = config.costModel() == CostModelKind.FEDERATION;
            this.tally = withBreakdown ? new Tally() : null;
        }

        double operation(ExecutableNormalizedOperation operation) {
            GraphQLObjectType root = switch (operation.getOperation()) {
                case QUERY -> schema.getQueryType();
                case MUTATION -> schema.getMutationType();
                case SUBSCRIPTION -> schema.getSubscriptionType();
            };
            double total = config.baseCost(operation.getOperation());
            Object context = sizes.rootContext();
            for (ExecutableNormalizedField field : operation.getTopLevelFields()) {
                total += field(field, root.getName(), context, tally);
            }
            return total;
        }

        @Nullable
        CostBreakdown breakdown() {
            return tally == null ? null : tally.toBreakdown();
        }

        private double field(
                ExecutableNormalizedField field, String parentType, @Nullable Object context, @Nullable Tally into) {
            if (field.getName().startsWith("__")) {
                return 0; // __typename and introspection: free, not traversed
            }
            FieldSite site = site(field, parentType);
            if (probe != null && context != null) {
                probe.observe(site, context);
            }
            List<SizeSource.Instance> instances = context == null ? null : sizes.instances(site, context);
            if (instances == null) {
                return 0;
            }
            double sum = 0;
            double count = 0;
            for (SizeSource.Instance instance : instances) {
                Collection<String> types = instance.concreteType() != null
                        ? List.of(instance.concreteType())
                        : site.weights().keySet();
                double best = 0;
                Tally bestTally = null;
                boolean first = true;
                // one concrete type at multiplicity 1 (nearly every instance of an actual-cost walk):
                // nothing to choose or scale, so children add straight into the parent's tally
                boolean direct = into != null && types.size() == 1 && instance.multiplicity() == 1;
                for (String type : types) {
                    Tally branch = into == null ? null : direct ? into : new Tally();
                    double children = children(field, type, instance.context(), branch);
                    double item = federation ? site.weights().get(type) + children : children;
                    if (first || item > best) {
                        best = item;
                        bestTally = branch;
                        first = false;
                    }
                }
                sum += instance.multiplicity() * best;
                count += instance.multiplicity();
                if (into != null && bestTally != null && !direct) {
                    into.addScaled(bestTally, instance.multiplicity());
                }
            }
            double argumentCost =
                    argumentCosts.computeIfAbsent(site, s -> arguments.of(s.field(), s.definition(), s.parentType()));
            double cost;
            if (federation) {
                cost = Math.max(0, argumentCost + sum);
            } else {
                double ownWeight = site.weights().values().stream()
                        .mapToDouble(Double::doubleValue)
                        .max()
                        .orElse(0);
                cost = Math.max(0, ownWeight + argumentCost) + sum;
            }
            if (into != null) {
                into.add(site.coordinate(), count, cost);
            }
            return cost;
        }

        /** {@code children(f, C)}: the selections of {@code field} that apply to concrete type {@code type}. */
        private double children(
                ExecutableNormalizedField field, String type, @Nullable Object context, @Nullable Tally into) {
            double total = 0;
            for (ExecutableNormalizedField child : field.getChildren()) {
                if (child.getObjectTypeNames().contains(type)) {
                    total += field(child, type, context, into);
                }
            }
            return total;
        }

        private FieldSite site(ExecutableNormalizedField field, String parentType) {
            return sites.computeIfAbsent(field, f -> new HashMap<>()).computeIfAbsent(parentType, type -> {
                GraphQLObjectType parent = schema.getObjectType(type);
                GraphQLFieldDefinition definition = parent.getFieldDefinition(field.getName());
                String typenameKey = null;
                for (ExecutableNormalizedField child : field.getChildren()) {
                    if (child.getName().equals("__typename")) {
                        typenameKey = child.getResultKey();
                        break;
                    }
                }
                return new FieldSite(
                        field,
                        type,
                        definition,
                        type + "." + field.getName(),
                        listDepth(definition.getType()),
                        model.listSize(type, field.getName()).orElse(null),
                        model.fieldWeights(type, field.getName()),
                        typenameKey);
            });
        }

        private static int listDepth(GraphQLType type) {
            int depth = 0;
            GraphQLType current = GraphQLTypeUtil.unwrapNonNull(type);
            while (GraphQLTypeUtil.isList(current)) {
                depth++;
                current = GraphQLTypeUtil.unwrapNonNull(GraphQLTypeUtil.unwrapOne(current));
            }
            return depth;
        }
    }

    /** Per-coordinate counts and inclusive costs, merged bottom-up along the chosen branches. */
    private static final class Tally {
        private final Map<String, double[]> entries = new HashMap<>();

        void add(String coordinate, double count, double cost) {
            double[] entry = entries.computeIfAbsent(coordinate, c -> new double[2]);
            entry[0] += count;
            entry[1] += cost;
        }

        void addScaled(Tally other, double factor) {
            other.entries.forEach((coordinate, entry) -> add(coordinate, entry[0] * factor, entry[1] * factor));
        }

        CostBreakdown toBreakdown() {
            Map<String, CostBreakdown.Entry> sorted = new TreeMap<>();
            entries.forEach((coordinate, entry) -> sorted.put(coordinate, new CostBreakdown.Entry(entry[0], entry[1])));
            return new CostBreakdown(sorted);
        }
    }
}
