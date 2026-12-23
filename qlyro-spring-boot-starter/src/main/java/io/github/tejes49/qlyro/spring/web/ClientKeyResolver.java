package io.github.tejes49.qlyro.spring.web;

import org.springframework.graphql.server.WebGraphQlRequest;
import reactor.core.publisher.Mono;

/**
 * SPI: finds the key of the client a request is charged to (CLAUDE.md §5.4). The key names the
 * client's budget bucket and is put in the request's {@code GraphQLContext} under
 * {@code QlyroContextKeys.CLIENT_KEY}.
 *
 * <p>Built in, chosen by {@code qlyro.budget.client-key}: {@link HeaderClientKeyResolver}
 * ({@code header:<name>}), {@link PrincipalClientKeyResolver} ({@code principal}) and
 * {@link RemoteAddressClientKeyResolver} ({@code remote-address}). Define a bean to use your own.
 */
@FunctionalInterface
public interface ClientKeyResolver {

    /**
     * Finds the client key.
     *
     * @param request the GraphQL HTTP request
     * @return the key, or an empty {@code Mono} when there is none (the request then uses
     *     {@code qlyro.budget.anonymous-key}); a blank key counts as none
     */
    Mono<String> resolve(WebGraphQlRequest request);
}
