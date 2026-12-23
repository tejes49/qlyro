package io.github.tejes49.qlyro.spring.web;

import org.jspecify.annotations.Nullable;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import reactor.core.publisher.Mono;

/**
 * Uses the authenticated user's name ({@link Authentication#getName()}) as the client key
 * ({@code qlyro.budget.client-key=principal}; needs Spring Security).
 *
 * <p>WebFlux: read from {@link ReactiveSecurityContextHolder}. Spring MVC: read from
 * {@link SecurityContextHolder} on the request thread, when {@link #resolve} is called. Anonymous or
 * unauthenticated requests give no key, so they share {@code qlyro.budget.anonymous-key}.
 */
public final class PrincipalClientKeyResolver implements ClientKeyResolver {

    /** Creates the resolver. */
    public PrincipalClientKeyResolver() {}

    /**
     * Reads the current authentication.
     *
     * @param request the request (unused)
     * @return the user's name, or empty
     */
    @Override
    public Mono<String> resolve(WebGraphQlRequest request) {
        // read the thread-bound (MVC) context now, while still on the request thread
        @Nullable
        Authentication threadBound = SecurityContextHolder.getContext().getAuthentication();
        return ReactiveSecurityContextHolder.getContext()
                .mapNotNull(SecurityContext::getAuthentication)
                .switchIfEmpty(Mono.justOrEmpty(threadBound))
                .filter(PrincipalClientKeyResolver::identifiesAClient)
                .mapNotNull(Authentication::getName)
                .filter(name -> !name.isBlank());
    }

    private static boolean identifiesAClient(Authentication authentication) {
        return authentication.isAuthenticated() && !(authentication instanceof AnonymousAuthenticationToken);
    }
}
