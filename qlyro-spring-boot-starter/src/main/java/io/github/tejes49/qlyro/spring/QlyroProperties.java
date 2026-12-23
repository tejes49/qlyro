package io.github.tejes49.qlyro.spring;

import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.QlyroDirectives;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import io.github.tejes49.qlyro.spring.budget.RedisFailurePolicy;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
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

    /** Per-client points budgets ({@code qlyro.budget.*}). */
    private final Budget budget = new Budget();

    /** Calibration advisor ({@code qlyro.advisor.*}). */
    private final Advisor advisor = new Advisor();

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

    /**
     * Returns the budget settings.
     *
     * @return budget settings
     */
    public Budget getBudget() {
        return budget;
    }

    /**
     * Returns the calibration-advisor settings.
     *
     * @return the advisor settings
     */
    public Advisor getAdvisor() {
        return advisor;
    }

    /** Calibration advisor ({@code qlyro.advisor.*}). */
    public static class Advisor {

        /**
         * Whether to record observed list sizes from executed operations and suggest @listSize values
         * (exposed through the "qlyro" actuator endpoint). Off by default: turn it on while
         * calibrating, then off again; while on, requests allocate about 7% more.
         */
        private boolean enabled = false;

        /** Observed lists per field needed before a size is suggested. */
        private int minSamples = 200; // literal, so the configuration metadata shows it (= Advisor.DEFAULT_MIN_SAMPLES)

        /** Factor applied to the 95th percentile of observed sizes before rounding up. */
        private double headroom = 1.25; // literal for the metadata (= Advisor.DEFAULT_HEADROOM)

        /** How often to log a summary of the suggestions at INFO; unset (the default) logs nothing. */
        private @Nullable Duration logInterval;

        /** Creates the defaults. */
        public Advisor() {}

        /**
         * Returns whether the advisor records observed sizes.
         *
         * @return whether it is enabled
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Sets whether the advisor records observed sizes.
         *
         * @param enabled whether it is enabled
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Returns the observed lists needed before a size is suggested.
         *
         * @return the minimum sample count
         */
        public int getMinSamples() {
            return minSamples;
        }

        /**
         * Sets the observed lists needed before a size is suggested.
         *
         * @param minSamples the minimum sample count, at least 1
         */
        public void setMinSamples(int minSamples) {
            this.minSamples = minSamples;
        }

        /**
         * Returns the factor applied to the 95th percentile.
         *
         * @return the headroom
         */
        public double getHeadroom() {
            return headroom;
        }

        /**
         * Sets the factor applied to the 95th percentile.
         *
         * @param headroom the headroom, at least 1
         */
        public void setHeadroom(double headroom) {
            this.headroom = headroom;
        }

        /**
         * Returns how often a summary is logged.
         *
         * @return the interval, or {@code null} for never
         */
        public @Nullable Duration getLogInterval() {
            return logInterval;
        }

        /**
         * Sets how often a summary is logged.
         *
         * @param logInterval the interval, or {@code null} for never
         */
        public void setLogInterval(@Nullable Duration logInterval) {
            this.logInterval = logInterval;
        }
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

    /** Where budget buckets are kept ({@code qlyro.budget.store}). */
    public enum Store {
        /** In this JVM, bounded by {@code qlyro.budget.local.*}. */
        LOCAL,
        /** In Redis, shared by every instance (needs {@code bucket4j_jdk17-lettuce} and Lettuce). */
        REDIS
    }

    /** Per-client points budgets ({@code qlyro.budget.*}, CLAUDE.md §7.6). */
    public static class Budget {

        /** Whether each client gets a points budget (token bucket) that operations are charged to. */
        private boolean enabled = false;

        /** Most points a client's bucket holds. Must be at least qlyro.max-operation-cost. */
        private long capacity = 1000;

        /** Points restored to a client's bucket per second. */
        private long restoreRate = 50;

        /**
         * How the client key is found: "header:<name>", "principal" (Spring Security) or
         * "remote-address". Ignored when the application defines a ClientKeyResolver bean.
         */
        private String clientKey = "header:X-Api-Key";

        /** Bucket key used when no client key is found. All such clients share one bucket. */
        private String anonymousKey = "anonymous";

        /** Where buckets are kept. */
        private Store store = Store.LOCAL;

        private final Local local = new Local();

        private final Redis redis = new Redis();

        /** Creates the default budget settings. */
        public Budget() {}

        /**
         * Returns whether budgets are enabled.
         *
         * @return {@code true} if enabled
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Sets whether budgets are enabled.
         *
         * @param enabled {@code true} to enable
         */
        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        /**
         * Returns the bucket capacity in points.
         *
         * @return capacity
         */
        public long getCapacity() {
            return capacity;
        }

        /**
         * Sets the bucket capacity in points.
         *
         * @param capacity capacity, at least 1
         */
        public void setCapacity(long capacity) {
            this.capacity = capacity;
        }

        /**
         * Returns the restore rate in points per second.
         *
         * @return restore rate
         */
        public long getRestoreRate() {
            return restoreRate;
        }

        /**
         * Sets the restore rate in points per second.
         *
         * @param restoreRate restore rate, at least 1
         */
        public void setRestoreRate(long restoreRate) {
            this.restoreRate = restoreRate;
        }

        /**
         * Returns the client-key source.
         *
         * @return {@code header:<name>}, {@code principal} or {@code remote-address}
         */
        public String getClientKey() {
            return clientKey;
        }

        /**
         * Sets the client-key source.
         *
         * @param clientKey {@code header:<name>}, {@code principal} or {@code remote-address}
         */
        public void setClientKey(String clientKey) {
            this.clientKey = clientKey;
        }

        /**
         * Returns the key used when no client key is found.
         *
         * @return anonymous key
         */
        public String getAnonymousKey() {
            return anonymousKey;
        }

        /**
         * Sets the key used when no client key is found.
         *
         * @param anonymousKey anonymous key
         */
        public void setAnonymousKey(String anonymousKey) {
            this.anonymousKey = anonymousKey;
        }

        /**
         * Returns where buckets are kept.
         *
         * @return the store
         */
        public Store getStore() {
            return store;
        }

        /**
         * Sets where buckets are kept.
         *
         * @param store the store
         */
        public void setStore(Store store) {
            this.store = store;
        }

        /**
         * Returns the local store settings.
         *
         * @return local store settings
         */
        public Local getLocal() {
            return local;
        }

        /**
         * Returns the Redis store settings.
         *
         * @return Redis store settings
         */
        public Redis getRedis() {
            return redis;
        }
    }

    /** Local bucket store ({@code qlyro.budget.local.*}). */
    public static class Local {

        /** Most client buckets kept in memory; the least recently used are evicted beyond it. */
        private long maxClients = 100_000;

        /** A client's bucket is dropped after this long without a request. */
        private Duration idleTimeout = Duration.ofHours(1);

        /** Creates the default local store settings. */
        public Local() {}

        /**
         * Returns the most client buckets kept.
         *
         * @return max clients
         */
        public long getMaxClients() {
            return maxClients;
        }

        /**
         * Sets the most client buckets kept.
         *
         * @param maxClients max clients, at least 1
         */
        public void setMaxClients(long maxClients) {
            this.maxClients = maxClients;
        }

        /**
         * Returns the idle timeout.
         *
         * @return idle timeout
         */
        public Duration getIdleTimeout() {
            return idleTimeout;
        }

        /**
         * Sets the idle timeout.
         *
         * @param idleTimeout idle timeout, positive
         */
        public void setIdleTimeout(Duration idleTimeout) {
            this.idleTimeout = idleTimeout;
        }
    }

    /** Redis bucket store ({@code qlyro.budget.redis.*}). */
    public static class Redis {

        /** Prefix of the Redis keys holding buckets. */
        private String keyPrefix = "qlyro:bucket:";

        /**
         * Longest wait for Redis in one step (opening the connection, or one bucket operation). One probe
         * of an unavailable Redis costs at most about this much.
         */
        private Duration timeout = Duration.ofSeconds(1);

        /** After a Redis failure, how long Redis is left alone before one request tries it again. */
        private Duration retryAfterFailure = Duration.ofSeconds(30);

        /**
         * What happens to operations while Redis is unavailable: "open" serves them uncharged, "closed"
         * rejects them with QLYRO_THROTTLED.
         */
        private RedisFailurePolicy onFailure = RedisFailurePolicy.OPEN;

        /** Creates the default Redis store settings. */
        public Redis() {}

        /**
         * Returns the key prefix.
         *
         * @return key prefix
         */
        public String getKeyPrefix() {
            return keyPrefix;
        }

        /**
         * Sets the key prefix.
         *
         * @param keyPrefix key prefix
         */
        public void setKeyPrefix(String keyPrefix) {
            this.keyPrefix = keyPrefix;
        }

        /**
         * Returns the Redis timeout.
         *
         * @return timeout
         */
        public Duration getTimeout() {
            return timeout;
        }

        /**
         * Sets the Redis timeout.
         *
         * @param timeout timeout, positive
         */
        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        /**
         * Returns how long Redis is left alone after a failure.
         *
         * @return the circuit-breaker window
         */
        public Duration getRetryAfterFailure() {
            return retryAfterFailure;
        }

        /**
         * Sets how long Redis is left alone after a failure.
         *
         * @param retryAfterFailure the circuit-breaker window, positive
         */
        public void setRetryAfterFailure(Duration retryAfterFailure) {
            this.retryAfterFailure = retryAfterFailure;
        }

        /**
         * Returns the failure policy.
         *
         * @return the failure policy
         */
        public RedisFailurePolicy getOnFailure() {
            return onFailure;
        }

        /**
         * Sets the failure policy.
         *
         * @param onFailure the failure policy
         */
        public void setOnFailure(RedisFailurePolicy onFailure) {
            this.onFailure = onFailure;
        }
    }
}
