package io.github.tejes49.qlyro.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tejes49.qlyro.core.event.EstimatedEvent;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * {@code qlyro.budget.client-key=principal} on real servers: the authenticated user's name reaches the
 * instrumentation as the client key, on Spring MVC (thread-bound security context) and on WebFlux
 * (Reactor-context security context).
 */
class PrincipalClientKeyWebTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {

        final List<String> clientKeys = new CopyOnWriteArrayList<>();

        @Bean
        QlyroListener clientKeyRecorder() {
            return new QlyroListener() {
                @Override
                public void onEstimated(EstimatedEvent event) {
                    clientKeys.add(event.operation().clientKey());
                }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MvcSecurity {
        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .httpBasic(Customizer.withDefaults())
                    .build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class WebFluxSecurity {
        @Bean
        SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
            return http.csrf(csrf -> csrf.disable())
                    .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
                    .httpBasic(Customizer.withDefaults())
                    .build();
        }
    }

    @Test
    void springMvcUsesTheAuthenticatedUser() throws Exception {
        assertClientKeys(WebApplicationType.SERVLET, MvcSecurity.class);
    }

    @Test
    void webFluxUsesTheAuthenticatedUser() throws Exception {
        assertClientKeys(WebApplicationType.REACTIVE, WebFluxSecurity.class);
    }

    private static void assertClientKeys(WebApplicationType type, Class<?> security) throws Exception {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(App.class, security)
                .web(type)
                .properties(
                        "server.port=0",
                        "spring.data.redis.repositories.enabled=false",
                        "spring.security.user.name=alice",
                        "spring.security.user.password=secret",
                        "qlyro.budget.enabled=true",
                        "qlyro.budget.client-key=principal",
                        "qlyro.budget.anonymous-key=guests")
                .run()) {
            int port = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));

            assertThat(post(port, "alice:secret")).isEqualTo(200);
            assertThat(post(port, null)).isEqualTo(200);

            assertThat(context.getBean(App.class).clientKeys).containsExactly("alice", "guests");
        }
    }

    private static int post(int port, @Nullable String credentials) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"{ __typename }\"}"));
        if (credentials != null) {
            request.header(
                    "Authorization",
                    "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }
}
