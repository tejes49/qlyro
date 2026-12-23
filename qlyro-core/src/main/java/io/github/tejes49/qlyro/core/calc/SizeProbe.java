package io.github.tejes49.qlyro.core.calc;

import graphql.normalized.ExecutableNormalizedField;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.ListSizeSpec;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Reports list lengths of the response to a {@link ListSizeObserver} during one actual-cost walk.
 * Only created when an observer is present, so a walk without one does no extra work.
 *
 * <p>What is observed mirrors where the estimate takes sizes from (§6.4): a list field reports its
 * own length; a field with {@code sizedFields} reports the length of each sized child under its own
 * coordinate, and those children are then skipped. Whether the estimate used a slicing argument (and
 * which size) is decided per normalized field, from the same coerced arguments as the estimate. For
 * nested lists only the outer length is reported.
 */
final class SizeProbe {

    private final ListSizeObserver observer;
    private final QlyroConfig config;
    private final Set<ExecutableNormalizedField> sizedByParent = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<FieldSite, Double> slicedSizes = new IdentityHashMap<>();

    SizeProbe(ListSizeObserver observer, QlyroConfig config) {
        this.observer = observer;
        this.config = config;
    }

    /** Observes a field under one parent instance; call before walking its children. */
    void observe(FieldSite site, Object parentContext) {
        if (!(parentContext instanceof Map<?, ?> parent) || sizedByParent.contains(site.field())) {
            return;
        }
        ListSizeSpec spec = site.listSize();
        boolean sizesChildren = spec != null && !spec.sizedFields().isEmpty();
        if (!sizesChildren && site.listDepth() == 0) {
            return;
        }
        Object value = parent.get(site.field().getResultKey());
        if (value == null) {
            return; // null or missing: no list to measure
        }
        if (sizesChildren) {
            if (value instanceof List<?> objects) {
                for (Object object : objects) {
                    sizedChildren(site, spec, object);
                }
            } else {
                sizedChildren(site, spec, value);
            }
        } else if (value instanceof List<?> list) {
            report(site, list.size());
        }
    }

    private void sizedChildren(FieldSite site, ListSizeSpec spec, @Nullable Object object) {
        for (ExecutableNormalizedField child : site.field().getChildren()) {
            if (spec.sizedFields().contains(child.getName())) {
                sizedByParent.add(child);
                if (object instanceof Map<?, ?> map && map.get(child.getResultKey()) instanceof List<?> list) {
                    report(site, list.size());
                }
            }
        }
    }

    private void report(FieldSite site, int length) {
        double requested = slicedSizes.computeIfAbsent(site, s -> {
            Double size = EstimatedSizes.slicingSize(s, config);
            return size == null ? -1.0 : size;
        });
        if (requested >= 0) {
            observer.recordSliced(site.coordinate(), (long) Math.ceil(requested), length);
        } else {
            observer.recordAssumed(site.coordinate(), length);
        }
    }
}
