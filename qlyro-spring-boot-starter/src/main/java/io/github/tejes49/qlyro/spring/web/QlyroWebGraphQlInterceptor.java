package io.github.tejes49.qlyro.spring.web;

import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
import io.github.tejes49.qlyro.core.engine.QlyroReport;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.http.HttpHeaders;
import reactor.core.publisher.Mono;

/**
 * Connects HTTP requests to QLYRO (CLAUDE.md §5.1, §7.5).
 *
 * <p>Before execution, when a {@link ClientKeyResolver} is configured (budgets enabled, or an
 * application bean), puts the client key into the request's {@code GraphQLContext} under
 * {@link QlyroContextKeys#CLIENT_KEY}; no key found means {@code qlyro.budget.anonymous-key}.
 *
 * <p>After execution, from the {@link QlyroReport} that {@code QlyroInstrumentation} left in the
 * {@code GraphQLContext}, adds (unless {@code qlyro.response.headers=false}):
 *
 * <ul>
 *   <li>{@code X-Qlyro-Cost: <requested points>} when the operation was priced (rejected ones included);
 *   <li>{@code RateLimit-Policy} and {@code RateLimit} ({@link RateLimitHeaders}) when the budget
 *       reported the client's bucket;
 *   <li>{@code Retry-After: <seconds>} when the operation was rejected with {@code QLYRO_THROTTLED}
 *       (not for a measure-mode would-throttle, which was served).
 * </ul>
 *
 * Operations that were never priced (parse or validation errors, analysis limits) get no cost header.
 */
public class QlyroWebGraphQlInterceptor implements WebGraphQlInterceptor {

    /** The cost header. */
    public static final String COST_HEADER = "X-Qlyro-Cost";

    private final boolean headers;
    private final @Nullable ClientKeyResolver clientKeys;
    private final String anonymousKey;

    /**
     * Creates an interceptor that only adds headers and sets no client key.
     *
     * @param headers whether to add headers ({@code qlyro.response.headers})
     */
    public QlyroWebGraphQlInterceptor(boolean headers) {
        this(headers, null, QlyroContextKeys.ANONYMOUS_CLIENT_KEY);
    }

    /**
     * Creates the interceptor.
     *
     * @param headers whether to add headers ({@code qlyro.response.headers})
     * @param clientKeys finds the client key, or {@code null} to set none
     * @param anonymousKey the key used when the resolver finds none ({@code qlyro.budget.anonymous-key})
     */
    public QlyroWebGraphQlInterceptor(boolean headers, @Nullable ClientKeyResolver clientKeys, String anonymousKey) {
        this.headers = headers;
        this.clientKeys = clientKeys;
        Objects.requireNonNull(anonymousKey, "anonymousKey");
        if (anonymousKey.isBlank()) {
            throw new IllegalArgumentException("qlyro.budget.anonymous-key must not be blank");
        }
        this.anonymousKey = anonymousKey;
    }

    /**
     * Sets the client key, executes the request, then adds the headers.
     *
     * @param request the request
     * @param chain the rest of the chain
     * @return the response, with headers when applicable
     */
    @Override
    public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
        Mono<WebGraphQlResponse> response = clientKeys == null
                ? chain.next(request)
                : Objects.requireNonNullElse(clientKeys.resolve(request), Mono.<String>empty())
                        .filter(key -> !key.isBlank())
                        .defaultIfEmpty(anonymousKey)
                        .flatMap(key -> {
                            request.configureExecutionInput((input, builder) -> {
                                input.getGraphQLContext().put(QlyroContextKeys.CLIENT_KEY, key);
                                return input;
                            });
                            return chain.next(request);
                        });
        return headers ? response.doOnNext(QlyroWebGraphQlInterceptor::addHeaders) : response;
    }

    private static void addHeaders(WebGraphQlResponse response) {
        @Nullable
        QlyroReport report = response.getExecutionInput().getGraphQLContext().get(QlyroContextKeys.REPORT);
        if (report == null) {
            return;
        }
        HttpHeaders responseHeaders = response.getResponseHeaders();
        if (report.estimate() != null) {
            responseHeaders.set(COST_HEADER, String.valueOf(report.requested()));
        }
        @Nullable BudgetSnapshot budget = report.budget();
        if (budget != null) {
            responseHeaders.set(RateLimitHeaders.POLICY, RateLimitHeaders.policy(budget));
            responseHeaders.set(
                    RateLimitHeaders.RATE_LIMIT,
                    RateLimitHeaders.rateLimit(budget, Math.max(0, report.charged() - report.refunded())));
        }
        if (report.rejected() && report.throttled()) {
            responseHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(report.retryAfterSeconds()));
        }
    }
}
