package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionResult;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.TestBookstore;
import io.github.tejes49.qlyro.spring.web.QlyroWebGraphQlInterceptor;
import io.github.tejes49.qlyro.spring.web.RateLimitHeaders;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.graphql.execution.DefaultExecutionGraphQlService;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.graphql.server.WebGraphQlHandler;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.http.HttpHeaders;

/** The Redis failure policies end to end: interceptor → instrumentation → Redis budget with Redis down. */
class RedisOutagePolicyTest {

    private static final Duration WINDOW = Duration.ofSeconds(30);

    private final AtomicInteger resolverCalls = new AtomicInteger();

    private final Bucket4jRedisBudgetTest.FakeRedis redis = new Bucket4jRedisBudgetTest.FakeRedis();
    private final AtomicLong now = new AtomicLong(1_000_000_000_000L);

    private ApplicationContextRunner runner(RedisFailurePolicy onFailure) {
        return runner(onFailure, () -> {});
    }

    private ApplicationContextRunner runner(RedisFailurePolicy onFailure, Runnable duringExecution) {
        redis.down = true;
        Bucket4jRedisBudget budget = new Bucket4jRedisBudget(
                redis,
                BudgetPolicyResolver.global(new BudgetPolicy(1000, 50)),
                new Bucket4jRedisBudget.Options(Duration.ofSeconds(1), WINDOW, onFailure),
                now::get);
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        QlyroAutoConfiguration.class,
                        QlyroBudgetAutoConfiguration.class,
                        GraphQlAutoConfiguration.class))
                .withBean(RuntimeWiringConfigurer.class, () -> TestBookstore.wiring(resolverCalls, duringExecution))
                .withBean(CostBudget.class, () -> budget)
                .withPropertyValues("qlyro.mode=enforce", "qlyro.budget.enabled=true");
    }

    private static WebGraphQlResponse home(AssertableApplicationContext context) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", "client-1");
        WebGraphQlResponse response = WebGraphQlHandler.builder(
                        new DefaultExecutionGraphQlService(context.getBean(GraphQlSource.class)))
                .interceptor(context.getBean(QlyroWebGraphQlInterceptor.class))
                .build()
                .handleRequest(TestBookstore.request(TestBookstore.HOME, headers))
                .block();
        assertThat(response).isNotNull();
        return response;
    }

    @Test
    void failOpenServesUncharged() {
        runner(RedisFailurePolicy.OPEN).run(context -> {
            WebGraphQlResponse response = home(context);

            ExecutionResult result = response.getExecutionResult();
            assertThat(result.getErrors()).isEmpty();
            assertThat(result.<Object>getData()).isNotNull();
            assertThat(response.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                    .isNull();
            assertThat(response.getResponseHeaders().getFirst(RateLimitHeaders.RATE_LIMIT))
                    .isNull();
            assertThat(response.getResponseHeaders().getFirst(QlyroWebGraphQlInterceptor.COST_HEADER))
                    .isEqualTo("162");
        });
    }

    @Test
    void anOperationServedUnchargedIsNotRefundedWhenRedisComesBackBeforeItFinishes() {
        redis.buckets.put("client-1", 500L);
        Runnable redisComesBack = () -> {
            redis.down = false;
            now.set(now.get() + WINDOW.toNanos() + 1);
        };
        runner(RedisFailurePolicy.OPEN, redisComesBack).run(context -> {
            // the breaker is open before the request arrives, so it is served uncharged
            CostBudget budget = context.getBean(CostBudget.class);
            budget.refund("warm-up", 1);
            redis.calls.set(0);

            WebGraphQlResponse response = home(context);

            assertThat(response.getExecutionResult().getErrors()).isEmpty();
            assertThat(resolverCalls).hasPositiveValue();
            // Redis was back for the refund step (the snapshot probe closed the breaker), yet the
            // bucket is unchanged: only the snapshot read reached Redis, no refund of 120
            assertThat(((Bucket4jRedisBudget) budget).isAvailable()).isTrue();
            assertThat(redis.calls).hasValue(1);
            assertThat(redis.buckets).containsEntry("client-1", 500L).doesNotContainKey("warm-up");
            assertThat(response.getResponseHeaders().getFirst(RateLimitHeaders.RATE_LIMIT))
                    .isEqualTo("\"qlyro\";a=500;w=10");
        });
    }

    @Test
    void failClosedRejectsWithRetryAfterTheRemainingWindow() {
        runner(RedisFailurePolicy.CLOSED).run(context -> {
            WebGraphQlResponse response = home(context);

            ExecutionResult result = response.getExecutionResult();
            assertThat(result.<Object>getData()).isNull();
            assertThat(result.getErrors()).singleElement().satisfies(error -> {
                assertThat(error.getErrorType()).isEqualTo(QlyroErrorType.THROTTLED);
                assertThat(error.getExtensions())
                        .containsEntry("remaining", 0L)
                        .containsEntry("retryAfterSeconds", 30L);
            });
            assertThat(resolverCalls).hasValue(0);
            assertThat(response.getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                    .isEqualTo("30");
        });
    }
}
