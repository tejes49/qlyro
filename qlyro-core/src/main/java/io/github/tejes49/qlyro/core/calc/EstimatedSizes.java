package io.github.tejes49.qlyro.core.calc;

import graphql.normalized.ExecutableNormalizedField;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.ListSizeSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Sizes assumed before execution (CLAUDE.md §6.4). One instance per field, with multiplicity {@code n(f)}. */
final class EstimatedSizes implements SizeSource {

    /**
     * Context of an estimated instance: sizes handed down by the parent's {@code sizedFields}.
     *
     * @param sizedChildren direct child field name → size
     */
    record Context(Map<String, Double> sizedChildren) {
        static final Context EMPTY = new Context(Map.of());
    }

    private final QlyroConfig config;
    private final Map<ExecutableNormalizedField, SlicingViolation> violations = new IdentityHashMap<>();
    private final List<SlicingViolation> violationOrder = new ArrayList<>();

    EstimatedSizes(QlyroConfig config) {
        this.config = config;
    }

    List<SlicingViolation> violations() {
        return List.copyOf(violationOrder);
    }

    @Override
    public Object rootContext() {
        return Context.EMPTY;
    }

    @Override
    public List<Instance> instances(FieldSite site, Object parentContext) {
        Context parent = parentContext instanceof Context c ? c : Context.EMPTY;
        ListSizeSpec spec = site.listSize();
        Double handedDown = parent.sizedChildren().get(site.field().getName());

        if (spec != null && !spec.sizedFields().isEmpty()) {
            double size = handedDown != null ? handedDown : resolve(site, spec);
            Map<String, Double> children = new HashMap<>();
            for (String child : spec.sizedFields()) {
                children.put(child, size);
            }
            return List.of(new Instance(1, new Context(Map.copyOf(children)), null));
        }
        if (site.listDepth() == 0) {
            return List.of(new Instance(1, Context.EMPTY, null));
        }
        double n = handedDown != null ? handedDown : resolve(site, spec);
        double inner =
                clamp(spec != null && spec.assumedSize() != null ? spec.assumedSize() : config.defaultListSize());
        for (int level = 1; level < site.listDepth(); level++) {
            n *= inner;
        }
        return List.of(new Instance(n, Context.EMPTY, null));
    }

    /** {@code S(f)}: slicing arguments, else assumedSize, else the default list size; clamped. */
    private double resolve(FieldSite site, @Nullable ListSizeSpec spec) {
        if (spec != null && !spec.slicingArguments().isEmpty()) {
            List<String> provided = new ArrayList<>();
            double max = Double.NEGATIVE_INFINITY;
            Map<String, Object> arguments = site.field().getResolvedArguments();
            for (String path : spec.slicingArguments()) {
                Double value = sliceValue(arguments, path);
                if (value != null) {
                    provided.add(path);
                    max = Math.max(max, value);
                }
            }
            if (spec.requireOneSlicingArgument() && provided.size() != 1) {
                violations.computeIfAbsent(site.field(), f -> {
                    SlicingViolation violation =
                            new SlicingViolation(site.coordinate(), spec.slicingArguments(), provided);
                    violationOrder.add(violation);
                    return violation;
                });
            }
            if (!provided.isEmpty()) {
                return clamp(max);
            }
        }
        if (spec != null && spec.assumedSize() != null) {
            return clamp(spec.assumedSize());
        }
        return clamp(config.defaultListSize());
    }

    /**
     * The size slicing arguments give a field, as the estimate resolves it: {@code max(P)} over the
     * supplied or defaulted slicing values, clamped; {@code null} when the field has no slicing
     * arguments or none of them has a value (the estimate then falls back to {@code assumedSize} or
     * the default list size).
     */
    static @Nullable Double slicingSize(FieldSite site, QlyroConfig config) {
        ListSizeSpec spec = site.listSize();
        if (spec == null || spec.slicingArguments().isEmpty()) {
            return null;
        }
        double max = Double.NEGATIVE_INFINITY;
        boolean found = false;
        Map<String, Object> arguments = site.field().getResolvedArguments();
        for (String path : spec.slicingArguments()) {
            Double value = sliceValue(arguments, path);
            if (value != null) {
                found = true;
                max = Math.max(max, value);
            }
        }
        if (!found) {
            return null;
        }
        return Double.isNaN(max) || max < 0 ? 0 : Math.min(max, config.maxListSize());
    }

    /** Coerced value at a dot path: an integer counts as its value, a list as its length, else null. */
    private static @Nullable Double sliceValue(Map<String, Object> arguments, String path) {
        Object value = arguments;
        for (String segment : path.split("\\.", -1)) {
            if (!(value instanceof Map<?, ?> map)) {
                return null;
            }
            value = map.get(segment);
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof List<?> list) {
            return (double) list.size();
        }
        return null;
    }

    private double clamp(double size) {
        if (Double.isNaN(size) || size < 0) {
            return 0;
        }
        return Math.min(size, config.maxListSize());
    }
}
