package io.github.tejes49.qlyro.spring.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.LinkedMultiValueMap;
import reactor.core.publisher.Mono;

class ClientKeyResolverTest {

    private static WebGraphQlRequest request(HttpHeaders headers, @Nullable InetSocketAddress remote) {
        return new WebGraphQlRequest(
                URI.create("http://localhost/graphql"),
                headers,
                new LinkedMultiValueMap<>(),
                remote,
                Map.of(),
                Map.of("query", "{ __typename }"),
                "1",
                Locale.ENGLISH);
    }

    private static WebGraphQlRequest withHeader(String name, String value) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(name, value);
        return request(headers, null);
    }

    private static @Nullable String resolve(ClientKeyResolver resolver, WebGraphQlRequest request) {
        return resolver.resolve(request).block();
    }

    @Nested
    class Header {

        private final HeaderClientKeyResolver resolver = new HeaderClientKeyResolver("X-Api-Key");

        @Test
        void usesTheTrimmedHeaderValue() {
            assertThat(resolve(resolver, withHeader("X-Api-Key", "  key-1 "))).isEqualTo("key-1");
            assertThat(resolve(resolver, withHeader("x-api-key", "key-2"))).isEqualTo("key-2");
        }

        @Test
        void givesNoKeyWhenTheHeaderIsMissingOrBlank() {
            assertThat(resolve(resolver, request(new HttpHeaders(), null))).isNull();
            assertThat(resolve(resolver, withHeader("X-Api-Key", "  "))).isNull();
            assertThat(resolve(resolver, withHeader("Authorization", "key-1"))).isNull();
        }

        @Test
        void needsAHeaderName() {
            assertThat(new HeaderClientKeyResolver(" X-Client ").headerName()).isEqualTo("X-Client");
            assertThatThrownBy(() -> new HeaderClientKeyResolver(" ")).hasMessageContaining("blank");
        }
    }

    @Nested
    class RemoteAddress {

        private final RemoteAddressClientKeyResolver resolver = new RemoteAddressClientKeyResolver();

        @Test
        void usesThePeerIpAddress() {
            assertThat(resolve(resolver, request(new HttpHeaders(), new InetSocketAddress("127.0.0.1", 5000))))
                    .isEqualTo("127.0.0.1");
            assertThat(resolve(resolver, request(new HttpHeaders(), InetSocketAddress.createUnresolved("proxy", 1))))
                    .isEqualTo("proxy");
        }

        @Test
        void ignoresForwardedHeadersAndAMissingAddress() {
            HttpHeaders forwarded = new HttpHeaders();
            forwarded.set("X-Forwarded-For", "203.0.113.7");
            assertThat(resolve(resolver, request(forwarded, new InetSocketAddress("10.0.0.1", 5000))))
                    .isEqualTo("10.0.0.1");
            assertThat(resolve(resolver, request(new HttpHeaders(), null))).isNull();
        }
    }

    @Nested
    class Principal {

        private final PrincipalClientKeyResolver resolver = new PrincipalClientKeyResolver();
        private final WebGraphQlRequest request = request(new HttpHeaders(), null);

        @AfterEach
        void clearThreadContext() {
            SecurityContextHolder.clearContext();
        }

        @Test
        void webFluxReadsTheReactiveSecurityContext() {
            Mono<String> key = resolver.resolve(request)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(
                            UsernamePasswordAuthenticationToken.authenticated("alice", null, List.of())));

            assertThat(key.block()).isEqualTo("alice");
        }

        @Test
        void mvcReadsTheThreadBoundSecurityContext() {
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated("bob", null, List.of()));

            Mono<String> key = resolver.resolve(request);
            SecurityContextHolder.clearContext(); // resolved on the request thread, before subscription

            assertThat(key.block()).isEqualTo("bob");
        }

        @Test
        void anonymousOrUnauthenticatedUsersGiveNoKey() {
            SecurityContextHolder.getContext()
                    .setAuthentication(new AnonymousAuthenticationToken(
                            "k", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
            assertThat(resolve(resolver, request)).isNull();

            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated("carol", "secret"));
            assertThat(resolve(resolver, request)).isNull();

            SecurityContextHolder.clearContext();
            assertThat(resolve(resolver, request)).isNull();
        }
    }
}
