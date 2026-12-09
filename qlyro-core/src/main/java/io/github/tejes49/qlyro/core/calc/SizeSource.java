package io.github.tejes49.qlyro.core.calc;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Where the walk gets sizes from: assumptions before execution ({@link EstimatedSizes}, §6.4) or the
 * response data ({@link ActualSizes}, §6.8). The walk itself is the same for both.
 */
interface SizeSource {

    /**
     * Returns the context of the operation's root fields.
     *
     * @return the root context
     */
    Object rootContext();

    /**
     * Returns the instances of a field produced under one parent instance. Federation multiplies each
     * instance's item cost by its multiplicity; IBM multiplies its children's cost.
     *
     * @param site the field
     * @param parentContext context of the parent instance
     * @return the instances (empty if the field produced nothing, e.g. {@code null}), or {@code null}
     *     if the field is missing from the data altogether, which makes it cost 0
     */
    @Nullable
    List<Instance> instances(FieldSite site, Object parentContext);

    /**
     * Instances of a field that share a cost.
     *
     * @param multiplicity how many such instances
     * @param context context passed to the instance's children
     * @param concreteType concrete type if known (from {@code __typename}), else {@code null} to take
     *     the maximum over the possible types
     */
    record Instance(
            double multiplicity,
            @Nullable Object context,
            @Nullable String concreteType) {}
}
