package io.github.tejes49.qlyro.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.ExecutionResultImpl;
import graphql.language.OperationDefinition.Operation;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
import io.github.tejes49.qlyro.core.engine.QlyroErrorType;
import io.github.tejes49.qlyro.core.engine.QlyroReport;
import io.github.tejes49.qlyro.core.event.OperationInfo;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.graphql.support.DefaultExecutionGraphQlResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.util.LinkedMultiValueMap;

class QlyroWebGraphQlInterceptorTest {

    private static final WebGraphQlRequest REQUEST = new WebGraphQlRequest(
            URI.create("http://localhost/graphql"),
            new HttpHeaders(),
            new LinkedMultiValueMap<>(),
            new InetSocketAddress("localhost", 8080),
            Map.of(),
            Map.of("query", "{ products { pageInfo { hasNextPage } } }"),
            "1",
            Locale.ENGLISH);

    private static @Nullable String costHeader(QlyroWebGraphQlInterceptor interceptor, @Nullable CostResult estimate) {
        ExecutionInput input = ExecutionInput.newExecutionInput("{ x }").build();
        if (estimate != null) {
            input.getGraphQLContext()
                    .put(
                            QlyroContextKeys.REPORT,
                            new QlyroReport(
                                    new OperationInfo(Operation.QUERY, null, "anonymous"),
                                    Mode.ENFORCE,
                                    CostModelKind.FEDERATION,
                                    1000,
                                    estimate,
                                    null,
                                    List.of(),
                                    true,
                                    0,
                                    0,
                                    null,
                                    0));
        }
        ExecutionResult result = ExecutionResultImpl.newExecutionResult().build();
        WebGraphQlResponse response = interceptor
                .intercept(
                        REQUEST,
                        request -> reactor.core.publisher.Mono.just(
                                new WebGraphQlResponse(new DefaultExecutionGraphQlResponse(input, result))))
                .block();
        return response == null ? null : response.getResponseHeaders().getFirst(QlyroWebGraphQlInterceptor.COST_HEADER);
    }

    @Test
    void addsTheRequestedCostHeader() {
        assertThat(costHeader(new QlyroWebGraphQlInterceptor(true), new CostResult(161.2, List.of(), null)))
                .isEqualTo("162");
    }

    @Test
    void addsNoHeaderWhenDisabledOrUnpriced() {
        assertThat(costHeader(new QlyroWebGraphQlInterceptor(false), new CostResult(162, List.of(), null)))
                .isNull();
        assertThat(costHeader(new QlyroWebGraphQlInterceptor(true), null)).isNull();
    }

    private static final OperationInfo HOME = new OperationInfo(Operation.QUERY, "Home", "client-1");

    private static WebGraphQlResponse respond(
            QlyroWebGraphQlInterceptor interceptor, WebGraphQlRequest request, @Nullable QlyroReport report) {
        WebGraphQlResponse response = interceptor
                .intercept(request, next -> {
                    ExecutionInput input = next.toExecutionInput();
                    if (report != null) {
                        input.getGraphQLContext().put(QlyroContextKeys.REPORT, report);
                    }
                    return reactor.core.publisher.Mono.just(new WebGraphQlResponse(new DefaultExecutionGraphQlResponse(
                            input, ExecutionResultImpl.newExecutionResult().build())));
                })
                .block();
        assertThat(response).isNotNull();
        return response;
    }

    private static QlyroReport report(
            Mode mode,
            boolean executed,
            List<QlyroErrorType> violations,
            long charged,
            long refunded,
            @Nullable BudgetSnapshot budget,
            long retryAfterSeconds) {
        return new QlyroReport(
                HOME,
                mode,
                CostModelKind.FEDERATION,
                1000,
                new CostResult(162, List.of(), null),
                null,
                violations,
                executed,
                charged,
                refunded,
                budget,
                retryAfterSeconds);
    }

    @Test
    void putsTheResolvedClientKeyIntoTheGraphQlContext() {
        QlyroWebGraphQlInterceptor interceptor =
                new QlyroWebGraphQlInterceptor(true, request -> reactor.core.publisher.Mono.just("key-1"), "anonymous");

        WebGraphQlResponse response = respond(interceptor, REQUEST, null);

        assertThat(response.getExecutionInput().getGraphQLContext().<String>get(QlyroContextKeys.CLIENT_KEY))
                .isEqualTo("key-1");
    }

    @Test
    void usesTheAnonymousKeyWhenNoneOrABlankKeyIsFound() {
        ClientKeyResolver none = request -> reactor.core.publisher.Mono.empty();
        ClientKeyResolver blank = request -> reactor.core.publisher.Mono.just(" ");

        for (ClientKeyResolver resolver : List.of(none, blank)) {
            WebGraphQlResponse response =
                    respond(new QlyroWebGraphQlInterceptor(false, resolver, "guests"), REQUEST, null);
            assertThat(response.getExecutionInput().getGraphQLContext().<String>get(QlyroContextKeys.CLIENT_KEY))
                    .isEqualTo("guests");
        }
    }

    @Test
    void setsNoClientKeyWithoutAResolver() {
        WebGraphQlResponse response = respond(new QlyroWebGraphQlInterceptor(true), REQUEST, null);

        assertThat(response.getExecutionInput().getGraphQLContext().hasKey(QlyroContextKeys.CLIENT_KEY))
                .isFalse();
    }

    @Test
    void rejectsABlankAnonymousKey() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new QlyroWebGraphQlInterceptor(true, null, " "))
                .hasMessageContaining("anonymous-key");
    }

    @Test
    void addsRateLimitHeadersWhenTheBudgetReportedTheBucket() {
        QlyroReport charged = report(Mode.ENFORCE, true, List.of(), 162, 120, new BudgetSnapshot(1000, 958, 50), 0);

        HttpHeaders headers =
                respond(new QlyroWebGraphQlInterceptor(true), REQUEST, charged).getResponseHeaders();

        assertThat(headers.getFirst(RateLimitHeaders.POLICY)).isEqualTo("\"qlyro\";q=1000;w=20");
        assertThat(headers.getFirst(RateLimitHeaders.RATE_LIMIT)).isEqualTo("\"qlyro\";a=958;w=1;c=42");
        assertThat(headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull();
    }

    @Test
    void addsRetryAfterOnlyWhenThrottledInEnforceMode() {
        BudgetSnapshot bucket = new BudgetSnapshot(1000, 100, 50);
        QlyroReport throttled = report(Mode.ENFORCE, false, List.of(QlyroErrorType.THROTTLED), 0, 0, bucket, 2);
        QlyroReport wouldThrottle = report(Mode.MEASURE, true, List.of(QlyroErrorType.THROTTLED), 0, 0, bucket, 2);
        QlyroReport overMax = report(Mode.ENFORCE, false, List.of(QlyroErrorType.COST_LIMIT_EXCEEDED), 0, 0, bucket, 0);
        QlyroWebGraphQlInterceptor interceptor = new QlyroWebGraphQlInterceptor(true);

        assertThat(respond(interceptor, REQUEST, throttled).getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isEqualTo("2");
        assertThat(respond(interceptor, REQUEST, wouldThrottle)
                        .getResponseHeaders()
                        .getFirst(HttpHeaders.RETRY_AFTER))
                .isNull();
        assertThat(respond(interceptor, REQUEST, overMax).getResponseHeaders().getFirst(HttpHeaders.RETRY_AFTER))
                .isNull();
        assertThat(respond(new QlyroWebGraphQlInterceptor(false), REQUEST, throttled)
                        .getResponseHeaders()
                        .isEmpty())
                .isTrue();
    }
}
