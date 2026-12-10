package io.github.tejes49.qlyro.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.ExecutionResultImpl;
import graphql.language.OperationDefinition.Operation;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.calc.CostResult;
import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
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
                                    null));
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
}
