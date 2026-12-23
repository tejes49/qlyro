package io.github.tejes49.qlyro.spring.web;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.server.WebGraphQlRequest;
import reactor.core.publisher.Mono;

/**
 * Uses the first value of a request header as the client key ({@code qlyro.budget.client-key=
 * header:<name>}; the default is {@code header:X-Api-Key}). The value is trimmed; a missing or blank
 * header gives no key.
 */
public final class HeaderClientKeyResolver implements ClientKeyResolver {

    private final String headerName;

    /**
     * Creates the resolver.
     *
     * @param headerName the header to read, not blank
     */
    public HeaderClientKeyResolver(String headerName) {
        Objects.requireNonNull(headerName, "headerName");
        if (headerName.isBlank()) {
            throw new IllegalArgumentException("header name must not be blank");
        }
        this.headerName = headerName.trim();
    }

    /**
     * Returns the header name.
     *
     * @return the header name
     */
    public String headerName() {
        return headerName;
    }

    /**
     * Reads the header.
     *
     * @param request the request
     * @return the trimmed header value, or empty
     */
    @Override
    public Mono<String> resolve(WebGraphQlRequest request) {
        @Nullable String value = request.getHeaders().getFirst(headerName);
        return value == null || value.isBlank() ? Mono.empty() : Mono.just(value.trim());
    }
}
