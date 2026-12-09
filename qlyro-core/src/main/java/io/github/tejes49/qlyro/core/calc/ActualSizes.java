package io.github.tejes49.qlyro.core.calc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Sizes taken from the response data (CLAUDE.md §6.8). Contexts are the response objects themselves;
 * every element of a list is its own instance, so per-item sizes (e.g. review counts) are exact.
 */
final class ActualSizes implements SizeSource {

    private final Object data;

    ActualSizes(Object data) {
        this.data = data;
    }

    @Override
    public Object rootContext() {
        return data;
    }

    @Override
    public @Nullable List<Instance> instances(FieldSite site, Object parentContext) {
        if (!(parentContext instanceof Map<?, ?> parent)
                || !parent.containsKey(site.field().getResultKey())) {
            return null; // subtree missing from the data (e.g. nulled by an error): costs 0
        }
        Object value = parent.get(site.field().getResultKey());
        List<Instance> instances = new ArrayList<>();
        if (value == null) {
            return instances; // null field: n = 0
        }
        if (site.listDepth() == 0) {
            instances.add(instance(site, value));
        } else {
            collect(site, value, site.listDepth(), instances);
        }
        return instances;
    }

    /** Flattens nested lists; a null inner list contributes nothing, a null leaf counts as an item. */
    private static void collect(FieldSite site, Object list, int depth, List<Instance> into) {
        if (!(list instanceof List<?> items)) {
            return;
        }
        for (Object item : items) {
            if (depth == 1) {
                into.add(instance(site, item));
            } else if (item != null) {
                collect(site, item, depth - 1, into);
            }
        }
    }

    private static Instance instance(FieldSite site, @Nullable Object item) {
        String concreteType = null;
        if (site.typenameKey() != null
                && item instanceof Map<?, ?> object
                && object.get(site.typenameKey()) instanceof String typename
                && site.weights().containsKey(typename)) {
            concreteType = typename;
        }
        return new Instance(1, item, concreteType);
    }
}
