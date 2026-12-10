package io.github.tejes49.qlyro.spring;

import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.QlyroDirectives;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * QLYRO configuration properties, prefix {@code qlyro} (CLAUDE.md §8).
 *
 * <p>Weight overrides use bracket keys because coordinates contain dots:
 *
 * <pre>{@code
 * qlyro:
 *   weights:
 *     "[Query.search]": 25
 *     "[Product]": 2
 * }</pre>
 *
 * or {@code qlyro.weights.[Query.search]=25} in a properties file.
 */
@ConfigurationProperties("qlyro")
public class QlyroProperties {

    /** Whether QLYRO prices GraphQL operations at all. */
    private boolean enabled = true;

    /**
     * MEASURE never rejects and only reports; ENFORCE rejects operations that fail a check. Start
     * with measure, then switch to enforce.
     */
    private Mode mode = Mode.MEASURE;

    /**
     * FEDERATION charges every returned object (Apollo); IBM charges a list resolver once and scales
     * only what is under it.
     */
    private CostModelKind costModel = CostModelKind.FEDERATION;

    /** Highest estimated cost, in points, an operation may have. */
    private long maxOperationCost = 1000;

    /** List size assumed when neither a slicing argument nor @listSize(assumedSize) gives one. */
    private int defaultListSize = 50;

    /** Points added to every operation, by operation type. */
    private final BaseCost baseCost = new BaseCost();

    /**
     * Weight overrides, by schema coordinate: "[Type.field]" or "[Type]" (object, scalar or enum).
     * They take precedence over @cost. Use bracket keys, e.g. qlyro.weights.[Query.search]=25.
     */
    private Map<String, Double> weights = new LinkedHashMap<>();

    /** Guards on the normalized operation, applied before it is priced. */
    private final Analysis analysis = new Analysis();

    /** Whether operations made only of introspection fields skip the points budget. */
    private boolean skipIntrospection = true;

    /** How QLYRO's directives are added to the schema. */
    private final Schema schema = new Schema();

    /** Startup checks of the schema's cost directives. */
    private final Lint lint = new Lint();

    /** What QLYRO adds to GraphQL responses. */
    private final Response response = new Response();

    /** Micrometer metrics. */
    private final Metrics metrics = new Metrics();

    /** Creates the defaults; Spring binds {@code qlyro.*} onto them. */
    public QlyroProperties() {}

    /**
     * Returns the core configuration these properties describe.
     *
     * @return the configuration
     * @throws IllegalArgumentException if a value is out of range
     */
    public QlyroConfig toConfig() {
        return QlyroConfig.builder()
                .mode(mode)
                .costModel(costModel)
                .maxOperationCost(maxOperationCost)
                .defaultListSize(defaultListSize)
                .baseCostQuery(baseCost.query)
                .baseCostMutation(baseCost.mutation)
                .baseCostSubscription(baseCost.subscription)
                .weights(WeightOverrides.of(weights))
                .maxFields(analysis.maxFields)
                .maxDepth(analysis.maxDepth)
                .maxListSize(analysis.maxListSize)
                .skipIntrospection(skipIntrospection)
                .responseExtensions(response.extensions)
                .build();
    }

    /**
     * Returns whether QLYRO is enabled.
     *
     * @return the flag
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Sets whether QLYRO is enabled.
     *
     * @param enabled the flag
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Returns the mode.
     *
     * @return measure or enforce
     */
    public Mode getMode() {
        return mode;
    }

    /**
     * Sets the mode.
     *
     * @param mode measure or enforce
     */
    public void setMode(Mode mode) {
        this.mode = mode;
    }

    /**
     * Returns the cost model.
     *
     * @return federation or IBM
     */
    public CostModelKind getCostModel() {
        return costModel;
    }

    /**
     * Sets the cost model.
     *
     * @param costModel federation or IBM
     */
    public void setCostModel(CostModelKind costModel) {
        this.costModel = costModel;
    }

    /**
     * Returns the maximum operation cost.
     *
     * @return points
     */
    public long getMaxOperationCost() {
        return maxOperationCost;
    }

    /**
     * Sets the maximum operation cost.
     *
     * @param maxOperationCost points
     */
    public void setMaxOperationCost(long maxOperationCost) {
        this.maxOperationCost = maxOperationCost;
    }

    /**
     * Returns the default list size.
     *
     * @return size
     */
    public int getDefaultListSize() {
        return defaultListSize;
    }

    /**
     * Sets the default list size.
     *
     * @param defaultListSize size
     */
    public void setDefaultListSize(int defaultListSize) {
        this.defaultListSize = defaultListSize;
    }

    /**
     * Returns the base costs.
     *
     * @return base costs by operation type
     */
    public BaseCost getBaseCost() {
        return baseCost;
    }

    /**
     * Returns the weight overrides.
     *
     * @return coordinate to weight
     */
    public Map<String, Double> getWeights() {
        return weights;
    }

    /**
     * Sets the weight overrides.
     *
     * @param weights coordinate to weight
     */
    public void setWeights(Map<String, Double> weights) {
        this.weights = weights;
    }

    /**
     * Returns the analysis limits.
     *
     * @return the limits
     */
    public Analysis getAnalysis() {
        return analysis;
    }

    /**
     * Returns whether introspection skips the budget.
     *
     * @return the flag
     */
    public boolean isSkipIntrospection() {
        return skipIntrospection;
    }

    /**
     * Sets whether introspection skips the budget.
     *
     * @param skipIntrospection the flag
     */
    public void setSkipIntrospection(boolean skipIntrospection) {
        this.skipIntrospection = skipIntrospection;
    }

    /**
     * Returns the schema settings.
     *
     * @return schema settings
     */
    public Schema getSchema() {
        return schema;
    }

    /**
     * Returns the lint settings.
     *
     * @return lint settings
     */
    public Lint getLint() {
        return lint;
    }

    /**
     * Returns the response settings.
     *
     * @return response settings
     */
    public Response getResponse() {
        return response;
    }

    /**
     * Returns the metrics settings.
     *
     * @return metrics settings
     */
    public Metrics getMetrics() {
        return metrics;
    }

    /** Base cost by operation type ({@code qlyro.base-cost.*}). */
    public static class BaseCost {

        /** Points added to every query. */
        private double query = 0;

        /** Points added to every mutation; never refunded. */
        private double mutation = 10;

        /** Points added to every subscription. */
        private double subscription = 0;

        /** Creates the defaults (0 / 10 / 0). */
        public BaseCost() {}

        /**
         * Returns the query base cost.
         *
         * @return points
         */
        public double getQuery() {
            return query;
        }

        /**
         * Sets the query base cost.
         *
         * @param query points
         */
        public void setQuery(double query) {
            this.query = query;
        }

        /**
         * Returns the mutation base cost.
         *
         * @return points
         */
        public double getMutation() {
            return mutation;
        }

        /**
         * Sets the mutation base cost.
         *
         * @param mutation points
         */
        public void setMutation(double mutation) {
            this.mutation = mutation;
        }

        /**
         * Returns the subscription base cost.
         *
         * @return points
         */
        public double getSubscription() {
            return subscription;
        }

        /**
         * Sets the subscription base cost.
         *
         * @param subscription points
         */
        public void setSubscription(double subscription) {
            this.subscription = subscription;
        }
    }

    /** Analysis guards ({@code qlyro.analysis.*}). */
    public static class Analysis {

        /** Most fields the normalized operation may have; more is rejected (QLYRO_ANALYSIS_LIMIT). */
        private int maxFields = 10_000;

        /** Deepest field nesting the normalized operation may have; deeper is rejected. */
        private int maxDepth = 30;

        /** Cap applied to every list size used in cost estimates. */
        private int maxListSize = 100_000;

        /** Creates the defaults. */
        public Analysis() {}

        /**
         * Returns the field limit.
         *
         * @return most fields
         */
        public int getMaxFields() {
            return maxFields;
        }

        /**
         * Sets the field limit.
         *
         * @param maxFields most fields
         */
        public void setMaxFields(int maxFields) {
            this.maxFields = maxFields;
        }

        /**
         * Returns the depth limit.
         *
         * @return deepest nesting
         */
        public int getMaxDepth() {
            return maxDepth;
        }

        /**
         * Sets the depth limit.
         *
         * @param maxDepth deepest nesting
         */
        public void setMaxDepth(int maxDepth) {
            this.maxDepth = maxDepth;
        }

        /**
         * Returns the list size cap.
         *
         * @return largest list size
         */
        public int getMaxListSize() {
            return maxListSize;
        }

        /**
         * Sets the list size cap.
         *
         * @param maxListSize largest list size
         */
        public void setMaxListSize(int maxListSize) {
            this.maxListSize = maxListSize;
        }
    }

    /** Directive registration ({@code qlyro.schema.*}). */
    public static class Schema {

        /**
         * Whether QLYRO adds the @cost and @listSize directive definitions to the schema. Set to false
         * when the schema already declares them (e.g. a federation @link import).
         */
        private boolean registerDirectives = true;

        /** Which @cost definition to add: FEDERATION (weight: Int!) or IBM (weight: String!). */
        private QlyroDirectives.Dialect directiveDialect = QlyroDirectives.Dialect.FEDERATION;

        /** Creates the defaults. */
        public Schema() {}

        /**
         * Returns whether the directives are registered.
         *
         * @return the flag
         */
        public boolean isRegisterDirectives() {
            return registerDirectives;
        }

        /**
         * Sets whether the directives are registered.
         *
         * @param registerDirectives the flag
         */
        public void setRegisterDirectives(boolean registerDirectives) {
            this.registerDirectives = registerDirectives;
        }

        /**
         * Returns the directive dialect.
         *
         * @return federation or IBM
         */
        public QlyroDirectives.Dialect getDirectiveDialect() {
            return directiveDialect;
        }

        /**
         * Sets the directive dialect.
         *
         * @param directiveDialect federation or IBM
         */
        public void setDirectiveDialect(QlyroDirectives.Dialect directiveDialect) {
            this.directiveDialect = directiveDialect;
        }
    }

    /** Schema lint at startup ({@code qlyro.lint.*}). */
    public static class Lint {

        /** Whether lint ERRORs (e.g. an unknown slicing argument) fail application startup. */
        private boolean failOnError = true;

        /** Creates the defaults. */
        public Lint() {}

        /**
         * Returns whether lint errors fail startup.
         *
         * @return the flag
         */
        public boolean isFailOnError() {
            return failOnError;
        }

        /**
         * Sets whether lint errors fail startup.
         *
         * @param failOnError the flag
         */
        public void setFailOnError(boolean failOnError) {
            this.failOnError = failOnError;
        }
    }

    /** Response additions ({@code qlyro.response.*}). */
    public static class Response {

        /** Whether responses carry the extensions.cost block. */
        private boolean extensions = true;

        /** Whether responses carry the X-Qlyro-Cost header. */
        private boolean headers = true;

        /** Creates the defaults. */
        public Response() {}

        /**
         * Returns whether {@code extensions.cost} is added.
         *
         * @return the flag
         */
        public boolean isExtensions() {
            return extensions;
        }

        /**
         * Sets whether {@code extensions.cost} is added.
         *
         * @param extensions the flag
         */
        public void setExtensions(boolean extensions) {
            this.extensions = extensions;
        }

        /**
         * Returns whether headers are added.
         *
         * @return the flag
         */
        public boolean isHeaders() {
            return headers;
        }

        /**
         * Sets whether headers are added.
         *
         * @param headers the flag
         */
        public void setHeaders(boolean headers) {
            this.headers = headers;
        }
    }

    /** Micrometer metrics ({@code qlyro.metrics.*}). */
    public static class Metrics {

        /** Whether QLYRO records metrics when a MeterRegistry is available. */
        private boolean enabled = true;

        /** Whether metrics are tagged with the operation name (watch the cardinality). */
        private boolean operationNameTag = false;

        /** Creates the defaults. */
        public Metrics() {}

        /**
         * Returns whether metrics are recorded.
         *
         * @return the flag
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Sets whether metrics are recorded.
         *
         * @param enabled the flag
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Returns whether the operation name is a tag.
         *
         * @return the flag
         */
        public boolean isOperationNameTag() {
            return operationNameTag;
        }

        /**
         * Sets whether the operation name is a tag.
         *
         * @param operationNameTag the flag
         */
        public void setOperationNameTag(boolean operationNameTag) {
            this.operationNameTag = operationNameTag;
        }
    }
}
