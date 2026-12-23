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

    private final AtomicInteger resolverCalls = new AtomicInteger();

    private ApplicationContextRunner runner(RedisFailurePolicy onFailure) {
        Bucket4jRedisBudgetTest.FakeRedis redis = new Bucket4jRedisBudgetTest.FakeRedis();
        redis.down = true;
        long frozen = System.nanoTime();
        Bucket4jRedisBudget budget = new Bucket4jRedisBudget(
                redis,
                BudgetPolicyResolver.global(new BudgetPolicy(1000, 50)),
                new Bucket4jRedisBudget.Options(Duration.ofSeconds(1), Duration.ofSeconds(30), onFailure),
                () -> frozen);
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        QlyroAutoConfiguration.class,
                        QlyroBudgetAutoConfiguration.class,
                        GraphQlAutoConfiguration.class))
                .withBean(RuntimeWiringConfigurer.class, () -> TestBookstore.wiring(resolverCalls))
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
