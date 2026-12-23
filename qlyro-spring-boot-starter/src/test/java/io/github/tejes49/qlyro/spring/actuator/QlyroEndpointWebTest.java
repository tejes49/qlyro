package io.github.tejes49.qlyro.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tejes49.qlyro.spring.TestBookstore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** The endpoint over HTTP on a real Spring MVC server: paths, content types, default exposure. */
class QlyroEndpointWebTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {

        @Bean
        RuntimeWiringConfigurer wiring() {
            return TestBookstore.wiring(new AtomicInteger());
        }

        @Bean
        SecurityFilterChain permitAll(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .build();
        }
    }

    private static ConfigurableApplicationContext start(String... properties) {
        return new SpringApplicationBuilder(App.class)
                .web(WebApplicationType.SERVLET)
                .properties("server.port=0", "spring.data.redis.repositories.enabled=false")
                .properties(properties)
                .run();
    }

    private static HttpResponse<String> get(ConfigurableApplicationContext context, String path, String accept)
            throws Exception {
        int port = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Accept", accept)
                .GET()
                .build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void post(ConfigurableApplicationContext context, String query) throws Exception {
        int port = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"" + query + "\"}"))
                .build();
        assertThat(CLIENT.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
                .isEqualTo(200);
    }

    @Test
    void servesJsonAndPlainTextWhenExposed() throws Exception {
        try (ConfigurableApplicationContext context = start(
                "management.endpoints.web.exposure.include=qlyro",
                "qlyro.advisor.enabled=true",
                "qlyro.advisor.min-samples=1")) {
            post(context, "{ featured { name } }");

            HttpResponse<String> summary = get(context, "/actuator/qlyro", "application/json");
            assertThat(summary.statusCode()).isEqualTo(200);
            assertThat(summary.headers().firstValue("Content-Type"))
                    .hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
            assertThat(summary.body()).contains("\"costModel\":\"federation\"", "\"operations\":1");

            for (String accept : new String[] {"*/*", "application/json"}) {
                HttpResponse<String> advisor = get(context, "/actuator/qlyro/advisor", accept);
                assertThat(advisor.statusCode()).isEqualTo(200);
                assertThat(advisor.headers().firstValue("Content-Type"))
                        .hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
                assertThat(advisor.body()).contains("\"coordinate\":\"Query.featured\"", "\"suggestedSize\":10");
            }

            for (String accept : new String[] {"*/*", "text/plain"}) {
                HttpResponse<String> sdl = get(context, "/actuator/qlyro/sdl", accept);
                assertThat(sdl.statusCode()).isEqualTo(200);
                assertThat(sdl.headers().firstValue("Content-Type"))
                        .hasValueSatisfying(type -> assertThat(type).startsWith("text/plain"));
                assertThat(sdl.body()).contains("featured: [Product!]! @listSize(assumedSize: 10)\n");
            }

            assertThat(get(context, "/actuator/qlyro/other", "*/*").statusCode())
                    .isEqualTo(404);
        }
    }

    @Test
    void isNotExposedByDefault() throws Exception {
        try (ConfigurableApplicationContext context = start()) {
            assertThat(get(context, "/actuator/qlyro", "application/json").statusCode())
                    .isEqualTo(404);
            assertThat(get(context, "/actuator/qlyro/sdl", "text/plain").statusCode())
                    .isEqualTo(404);
        }
    }
}
