package io.github.tejes49.qlyro.core;

import graphql.language.OperationDefinition;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import java.util.Objects;

/**
 * Immutable QLYRO configuration (CLAUDE.md §8, core part). Create with {@link #builder()} or
 * {@link #defaults()}.
 *
 * @param mode measure (never rejects) or enforce
 * @param costModel which formula prices fields (§6.5)
 * @param maxOperationCost the highest estimated cost an operation may have
 * @param defaultListSize list size used when neither a slicing argument nor {@code assumedSize}
 *     gives one (§6.4)
 * @param baseCostQuery points added to every query
 * @param baseCostMutation points added to every mutation; never refunded
 * @param baseCostSubscription points added to every subscription
 * @param weights configured weight overrides (§6.3)
 * @param maxFields analysis limit: most fields in the normalized operation (§6.9)
 * @param maxDepth analysis limit: deepest field nesting in the normalized operation (§6.9)
 * @param maxListSize cap applied to every list size (§6.4)
 * @param skipIntrospection whether pure-introspection operations skip the budget (§7.2)
 * @param responseExtensions whether results carry the {@code extensions.cost} block (§7.4)
 */
public record QlyroConfig(
        Mode mode,
        CostModelKind costModel,
        long maxOperationCost,
        int defaultListSize,
        double baseCostQuery,
        double baseCostMutation,
        double baseCostSubscription,
        WeightOverrides weights,
        int maxFields,
        int maxDepth,
        int maxListSize,
        boolean skipIntrospection,
        boolean responseExtensions) {

    private static final QlyroConfig DEFAULTS = builder().build();

    /**
     * Validates the configuration.
     *
     * @param mode mode
     * @param costModel cost model
     * @param maxOperationCost maximum cost, at least 0
     * @param defaultListSize default list size, at least 0
     * @param baseCostQuery query base cost, finite and at least 0
     * @param baseCostMutation mutation base cost, finite and at least 0
     * @param baseCostSubscription subscription base cost, finite and at least 0
     * @param weights weight overrides
     * @param maxFields field limit, at least 1
     * @param maxDepth depth limit, at least 1
     * @param maxListSize list size cap, at least 0
     * @param skipIntrospection whether introspection skips the budget
     * @param responseExtensions whether results carry {@code extensions.cost}
     */
    public QlyroConfig {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(costModel, "costModel");
        Objects.requireNonNull(weights, "weights");
        requireAtLeast("maxOperationCost", maxOperationCost, 0);
        requireAtLeast("defaultListSize", defaultListSize, 0);
        requireAtLeast("maxFields", maxFields, 1);
        requireAtLeast("maxDepth", maxDepth, 1);
        requireAtLeast("maxListSize", maxListSize, 0);
        requireBaseCost("baseCostQuery", baseCostQuery);
        requireBaseCost("baseCostMutation", baseCostMutation);
        requireBaseCost("baseCostSubscription", baseCostSubscription);
    }

    /**
     * Returns the default configuration: measure mode, federation model, max cost 1000, default list
     * size 50, base costs 0 / 10 / 0, no overrides, 10 000 fields, depth 30, list cap 100 000,
     * introspection skips the budget, {@code extensions.cost} on.
     *
     * @return the defaults
     */
    public static QlyroConfig defaults() {
        return DEFAULTS;
    }

    /**
     * Starts a builder initialised with the defaults.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Starts a builder initialised with this configuration.
     *
     * @return a new builder
     */
    public Builder toBuilder() {
        return new Builder(this);
    }

    /**
     * Returns the base cost of an operation type (§6.3).
     *
     * @param operation query, mutation or subscription
     * @return the configured base cost
     */
    public double baseCost(OperationDefinition.Operation operation) {
        return switch (operation) {
            case QUERY -> baseCostQuery;
            case MUTATION -> baseCostMutation;
            case SUBSCRIPTION -> baseCostSubscription;
        };
    }

    private static void requireAtLeast(String name, long value, long min) {
        if (value < min) {
            throw new IllegalArgumentException(name + " must be at least " + min + ", got " + value);
        }
    }

    private static void requireBaseCost(String name, double value) {
        if (!Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(name + " must be a finite number of at least 0, got " + value);
        }
    }

    /** Builder for {@link QlyroConfig}; starts from the defaults. */
    public static final class Builder {
        private Mode mode = Mode.MEASURE;
        private CostModelKind costModel = CostModelKind.FEDERATION;
        private long maxOperationCost = 1000;
        private int defaultListSize = 50;
        private double baseCostQuery = 0;
        private double baseCostMutation = 10;
        private double baseCostSubscription = 0;
        private WeightOverrides weights = WeightOverrides.none();
        private int maxFields = 10_000;
        private int maxDepth = 30;
        private int maxListSize = 100_000;
        private boolean skipIntrospection = true;
        private boolean responseExtensions = true;

        private Builder() {}

        private Builder(QlyroConfig config) {
            mode = config.mode;
            costModel = config.costModel;
            maxOperationCost = config.maxOperationCost;
            defaultListSize = config.defaultListSize;
            baseCostQuery = config.baseCostQuery;
            baseCostMutation = config.baseCostMutation;
            baseCostSubscription = config.baseCostSubscription;
            weights = config.weights;
            maxFields = config.maxFields;
            maxDepth = config.maxDepth;
            maxListSize = config.maxListSize;
            skipIntrospection = config.skipIntrospection;
            responseExtensions = config.responseExtensions;
        }

        /**
         * Sets the mode.
         *
         * @param mode measure or enforce
         * @return this builder
         */
        public Builder mode(Mode mode) {
            this.mode = mode;
            return this;
        }

        /**
         * Sets the cost model.
         *
         * @param costModel federation or IBM
         * @return this builder
         */
        public Builder costModel(CostModelKind costModel) {
            this.costModel = costModel;
            return this;
        }

        /**
         * Sets the maximum operation cost.
         *
         * @param maxOperationCost points
         * @return this builder
         */
        public Builder maxOperationCost(long maxOperationCost) {
            this.maxOperationCost = maxOperationCost;
            return this;
        }

        /**
         * Sets the default list size.
         *
         * @param defaultListSize size
         * @return this builder
         */
        public Builder defaultListSize(int defaultListSize) {
            this.defaultListSize = defaultListSize;
            return this;
        }

        /**
         * Sets the base cost of queries.
         *
         * @param points base cost
         * @return this builder
         */
        public Builder baseCostQuery(double points) {
            this.baseCostQuery = points;
            return this;
        }

        /**
         * Sets the base cost of mutations.
         *
         * @param points base cost
         * @return this builder
         */
        public Builder baseCostMutation(double points) {
            this.baseCostMutation = points;
            return this;
        }

        /**
         * Sets the base cost of subscriptions.
         *
         * @param points base cost
         * @return this builder
         */
        public Builder baseCostSubscription(double points) {
            this.baseCostSubscription = points;
            return this;
        }

        /**
         * Sets the weight overrides.
         *
         * @param weights overrides
         * @return this builder
         */
        public Builder weights(WeightOverrides weights) {
            this.weights = weights;
            return this;
        }

        /**
         * Sets the field-count analysis limit.
         *
         * @param maxFields most fields
         * @return this builder
         */
        public Builder maxFields(int maxFields) {
            this.maxFields = maxFields;
            return this;
        }

        /**
         * Sets the depth analysis limit.
         *
         * @param maxDepth deepest nesting
         * @return this builder
         */
        public Builder maxDepth(int maxDepth) {
            this.maxDepth = maxDepth;
            return this;
        }

        /**
         * Sets the list size cap.
         *
         * @param maxListSize largest list size used
         * @return this builder
         */
        public Builder maxListSize(int maxListSize) {
            this.maxListSize = maxListSize;
            return this;
        }

        /**
         * Sets whether pure-introspection operations skip the budget.
         *
         * @param skipIntrospection flag
         * @return this builder
         */
        public Builder skipIntrospection(boolean skipIntrospection) {
            this.skipIntrospection = skipIntrospection;
            return this;
        }

        /**
         * Sets whether results carry the {@code extensions.cost} block.
         *
         * @param responseExtensions flag
         * @return this builder
         */
        public Builder responseExtensions(boolean responseExtensions) {
            this.responseExtensions = responseExtensions;
            return this;
        }

        /**
         * Builds the configuration.
         *
         * @return the validated configuration
         * @throws IllegalArgumentException if a value is out of range
         */
        public QlyroConfig build() {
            return new QlyroConfig(
                    mode,
                    costModel,
                    maxOperationCost,
                    defaultListSize,
                    baseCostQuery,
                    baseCostMutation,
                    baseCostSubscription,
                    weights,
                    maxFields,
                    maxDepth,
                    maxListSize,
                    skipIntrospection,
                    responseExtensions);
        }
    }
}
