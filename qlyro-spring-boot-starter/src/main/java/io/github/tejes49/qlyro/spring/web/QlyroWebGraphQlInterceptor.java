package io.github.tejes49.qlyro.spring.web;

import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
import io.github.tejes49.qlyro.core.engine.QlyroReport;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import reactor.core.publisher.Mono;

/**
 * Adds {@code X-Qlyro-Cost: <requested points>} to HTTP responses (CLAUDE.md §7.5), read from the
 * {@link QlyroReport} that {@code QlyroInstrumentation} left in the request's {@code GraphQLContext}.
 * Operations that were never priced (parse or validation errors, analysis limits) get no header.
 */
public class QlyroWebGraphQlInterceptor implements WebGraphQlInterceptor {

    /** The cost header. */
    public static final String COST_HEADER = "X-Qlyro-Cost";

    private final boolean headers;

    /**
     * Creates the interceptor.
     *
     * @param headers whether to add headers ({@code qlyro.response.headers})
     */
    public QlyroWebGraphQlInterceptor(boolean headers) {
        this.headers = headers;
    }

    /**
     * Executes the request, then adds the cost header.
     *
     * @param request the request
     * @param chain the rest of the chain
     * @return the response, with the header when applicable
     */
    @Override
    public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
        if (!headers) {
            return chain.next(request);
        }
        return chain.next(request).doOnNext(response -> {
            @Nullable
            QlyroReport report =
                    response.getExecutionInput().getGraphQLContext().get(QlyroContextKeys.REPORT);
            if (report != null && report.estimate() != null) {
                response.getResponseHeaders().set(COST_HEADER, String.valueOf(report.requested()));
            }
        });
    }
}
