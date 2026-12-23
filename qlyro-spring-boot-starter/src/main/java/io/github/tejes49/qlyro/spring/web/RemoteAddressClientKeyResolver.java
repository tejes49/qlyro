package io.github.tejes49.qlyro.spring.web;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.server.WebGraphQlRequest;
import reactor.core.publisher.Mono;

/**
 * Uses the IP address of the connection's peer as the client key ({@code qlyro.budget.client-key=
 * remote-address}), from {@link WebGraphQlRequest#getRemoteAddress()}.
 *
 * <p>{@code X-Forwarded-For} and {@code Forwarded} are <b>not</b> trusted: behind a proxy or load
 * balancer every request then shares the proxy's address. To use the forwarded address, let the server
 * rewrite the remote address from trusted proxies (Spring Boot's {@code server.forward-headers-strategy})
 * so this resolver sees the real client.
 */
public final class RemoteAddressClientKeyResolver implements ClientKeyResolver {

    /** Creates the resolver. */
    public RemoteAddressClientKeyResolver() {}

    /**
     * Reads the remote address.
     *
     * @param request the request
     * @return the peer's IP address (or host string when unresolved), or empty when unknown
     */
    @Override
    public Mono<String> resolve(WebGraphQlRequest request) {
        @Nullable InetSocketAddress remote = request.getRemoteAddress();
        if (remote == null) {
            return Mono.empty();
        }
        @Nullable InetAddress address = remote.getAddress();
        return Mono.justOrEmpty(address != null ? address.getHostAddress() : remote.getHostString());
    }
}
