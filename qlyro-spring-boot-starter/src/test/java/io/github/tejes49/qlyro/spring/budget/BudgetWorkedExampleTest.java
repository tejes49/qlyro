package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.Ticker;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import io.github.bucket4j.TimeMeter;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.core.event.ThrottledEvent;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.TestBookstore;
import io.github.tejes49.qlyro.spring.web.QlyroWebGraphQlInterceptor;
import io.github.tejes49.qlyro.spring.web.RateLimitHeaders;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.graphql.execution.DefaultExecutionGraphQlService;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.graphql.server.WebGraphQlHandler;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.http.HttpHeaders;

/**
 * The worked example of CLAUDE.md §7.6 end to end (interceptor → instrumentation → Bucket4j local
 * budget → headers), on a frozen clock: capacity 1000, restore 50/s; {@code Home} charges 162 and
 * refunds 120, leaving 958; with 100 left it is throttled with {@code Retry-After: 2}.
 */
class BudgetWorkedExampleTest {

    private static final String CLIENT = "client-1";

    /** Frozen bucket clock: no refill happens unless a test advances it. */
    static final class FrozenClock implements TimeMeter {
        @Override
        public long currentTimeNanos() {
            return 0;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Bookstore {

        final AtomicInteger resolverCalls = new AtomicInteger();
        final List<ThrottledEvent> throttled = new CopyOnWriteArrayList<>();

        @Bean
        RuntimeWiringConfigurer bookstoreWiring() {
            return TestBookstore.wiring(resolverCalls);
        }

        @Bean
        CostBudget frozenBudget(BudgetPolicyResolver policies) {
            return new Bucket4jLocalBudget(
                    policies, 1000, Duration.ofHours(1), new FrozenClock(), Ticker.systemTicker(), Runnable::run);
        }

        @Bean
        QlyroListener throttleRecorder() {
            return new QlyroListener() {
                @Override
                public void onThrottled(ThrottledEvent event) {
                    throttled.add(event);
                }
            };
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class, QlyroBudgetAutoConfiguration.class, GraphQlAutoConfiguration.class))
            .withUserConfiguration(Bookstore.class)
            .withPropertyValues(
                    "qlyro.mode=enforce",
                    "qlyro.budget.enabled=true",
                    "qlyro.budget.capacity=1000",
                    "qlyro.budget.restore-rate=50");

    private static WebGraphQlResponse send(AssertableApplicationContext context, HttpHeaders headers) {
        WebGraphQlHandler handler = WebGraphQlHandler.builder(
                        new DefaultExecutionGraphQlService(context.getBean(GraphQlSource.class)))
                .interceptor(context.getBean(QlyroWebGraphQlInterceptor.class))
                .build();
        WebGraphQlResponse response = handler.handleRequest(TestBookstore.request(TestBookstore.HOME, headers))
                .block();
        assertThat(response).isNotNull();
        return response;
    }

    private static HttpHeaders apiKey(String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", key);
        return headers;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cost(ExecutionResult result) {
        return (Map<String, Object>) result.getExtensions().get("cost");
    }

    private void run(Consumer<AssertableApplicationContext> test, String... properties) {
        runner.withPropertyValues(properties).run(context -> {
            assertThat(context).hasNotFailed();
            test.accept(context);
        });
    }

    @Test
    void homeLeaves958AfterCharging162AndRefunding120() {
        run(context -> {
            WebGraphQlResponse response = send(context, apiKey(CLIENT));

            ExecutionResult result = response.getExecutionResult();
            assertThat(result.getErrors()).isEmpty();
            assertThat(cost(result))
                    .containsEntry("estimated", 162L)
                    .containsEntry("actual", 42L)
                    .containsEntry("budget", Map.of("capacity", 1000L, "remaining", 958L, "restoreRate", 50L));
            HttpHeaders headers = response.getResponseHeaders();
            assertThat(headers.getFirst(QlyroWebGraphQlInterceptor.COST_HEADER)).isEqualTo("162");
            assertThat(headers.getFirst(RateLimitHeaders.POLICY)).isEqualTo("\"qlyro\";q=1000;w=20");
            assertThat(headers.getFirst(RateLimitHeaders.RATE_LIMIT)).isEqualTo("\"qlyro\";a=958;w=1;c=42");
            assertThat(headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull();

            CostBudget budget = context.getBean(CostBudget.class);
            assertThat(budget.snapshot(CLIENT).orElseThrow().remaining()).isEqualTo(958);
            assertThat(budget.snapshot("someone-else").orElseThrow().remaining())
                    .isEqualTo(1000);
        });
    }

    @Test
    void with100LeftHomeIsThrottledWithoutRunningAResolver() {
        run(context -> {
            Bookstore bookstore = context.getBean(Bookstore.class);
            CostBudget budget = context.getBean(CostBudget.class);
            assertThat(budget.tryConsume(CLIENT, 900).remaining()).isEqualTo(100);

            WebGraphQlResponse response = send(context, apiKey(CLIENT));

            ExecutionResult result = response.getExecutionResult();
            assertThat(result.<Object>getData()).isNull();
            assertThat(result.getErrors()).singleElement().satisfies(error -> {
                assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.THROTTLED);
                assertThat(error.getMessage())
                        .isEqualTo("Cost budget exhausted: operation needs 162 points, 100 available. Retry in 2s.");
                assertThat(extensions(error))
                        .containsEntry("code", "QLYRO_THROTTLED")
                        .containsEntry("requestedCost", 162L)
                        .containsEntry("remaining", 100L)
                        .containsEntry("retryAfterSeconds", 2L);
            });
            assertThat(bookstore.resolverCalls).hasValue(0);
            HttpHeaders headers = response.getResponseHeaders();
            assertThat(headers.getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
            assertThat(headers.getFirst(QlyroWebGraphQlInterceptor.COST_HEADER)).isEqualTo("162");
            assertThat(headers.getFirst(RateLimitHeaders.RATE_LIMIT)).isEqualTo("\"qlyro\";a=100;w=18");
            assertThat(cost(result))
                    .containsEntry("budget", Map.of("capacity", 1000L, "remaining", 100L, "restoreRate", 50L))
                    .doesNotContainKey("actual");
            assertThat(budget.snapshot(CLIENT).orElseThrow().remaining()).isEqualTo(100);
            assertThat(bookstore.throttled).singleElement().satisfies(event -> {
                assertThat(event.wouldThrottle()).isFalse();
                assertThat(event.operation().clientKey()).isEqualTo(CLIENT);
            });
        });
    }

    @Test
    void measureModeServesAnEmptyBucketWithoutChargingIt() {
        run(
                context -> {
                    Bookstore bookstore = context.getBean(Bookstore.class);
                    CostBudget budget = context.getBean(CostBudget.class);
                    assertThat(budget.tryConsume(CLIENT, 1000).remaining()).isZero();

                    WebGraphQlResponse response = send(context, apiKey(CLIENT));

                    ExecutionResult result = response.getExecutionResult();
                    assertThat(result.getErrors()).isEmpty();
                    assertThat(result.<Object>getData()).isNotNull();
                    assertThat(bookstore.resolverCalls).hasPositiveValue();
                    assertThat(cost(result)).containsEntry("actual", 42L);
                    assertThat(budget.snapshot(CLIENT).orElseThrow().remaining())
                            .isZero();
                    assertThat(bookstore.throttled).singleElement().satisfies(event -> {
                        assertThat(event.wouldThrottle()).isTrue();
                        assertThat(event.requested()).isEqualTo(162);
                    });
                    HttpHeaders headers = response.getResponseHeaders();
                    assertThat(headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull();
                    assertThat(headers.getFirst(RateLimitHeaders.RATE_LIMIT)).isEqualTo("\"qlyro\";a=0;w=20");
                },
                "qlyro.mode=measure");
    }

    @Test
    void requestsWithoutAKeyShareTheAnonymousBucket() {
        run(
                context -> {
                    send(context, new HttpHeaders());
                    send(context, new HttpHeaders());

                    CostBudget budget = context.getBean(CostBudget.class);
                    assertThat(budget.snapshot("guests").orElseThrow().remaining())
                            .isEqualTo(1000 - 2 * 42);
                    assertThat(budget.snapshot("anonymous").orElseThrow().remaining())
                            .isEqualTo(1000);
                },
                "qlyro.budget.anonymous-key=guests");
    }

    private static Map<String, Object> extensions(GraphQLError error) {
        Map<String, Object> extensions = error.getExtensions();
        assertThat(extensions).isNotNull();
        return extensions;
    }
}
