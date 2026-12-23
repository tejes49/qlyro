package io.github.tejes49.qlyro.spring.metrics;

import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.spring.budget.Bucket4jRedisBudget;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Registers the gauge {@code qlyro.budget.redis.available} (1 while Redis is used, 0 while the Redis
 * budget's circuit breaker is open) once all singletons exist, when the budget is a
 * {@link Bucket4jRedisBudget}. Registers nothing for other budgets.
 */
public class RedisBudgetGauge implements SmartInitializingSingleton {

    /** The gauge name. */
    public static final String NAME = "qlyro.budget.redis.available";

    private final MeterRegistry registry;
    private final ObjectProvider<CostBudget> budget;

    /**
     * Creates the registrar.
     *
     * @param registry the meter registry
     * @param budget the application's cost budget, if any
     */
    public RedisBudgetGauge(MeterRegistry registry, ObjectProvider<CostBudget> budget) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.budget = Objects.requireNonNull(budget, "budget");
    }

    /** Registers the gauge when the budget is the Redis budget. */
    @Override
    public void afterSingletonsInstantiated() {
        register(registry, budget.getIfUnique());
    }

    /**
     * Registers the gauge for a Redis budget.
     *
     * @param registry the meter registry
     * @param budget any budget; only a {@link Bucket4jRedisBudget} gets a gauge
     * @return whether a gauge was registered
     */
    public static boolean register(MeterRegistry registry, @Nullable CostBudget budget) {
        if (!(budget instanceof Bucket4jRedisBudget redis)) {
            return false;
        }
        Gauge.builder(NAME, redis, b -> b.isAvailable() ? 1 : 0)
                .description("1 while the QLYRO Redis budget uses Redis, 0 while its circuit breaker is open")
                .strongReference(true)
                .register(registry);
        return true;
    }
}
