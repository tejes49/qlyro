package io.github.tejes49.qlyro.samples.bookstore;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The calibration advisor over HTTP (CLAUDE.md §9 Phase 6): {@code featured} assumes 50 products but
 * returns 3, so after 200 requests the advisor suggests {@code assumedSize: 5} (3 × 1.25 = 3.75 → 5)
 * and flags the field as over-estimating. Runs in its own application context, so the recorder
 * starts empty.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.application.name=qlyro-bookstore-advisor-it")
class AdvisorIT {

    private static final String FEATURED_LINE = "featured: [Product!]! @listSize(assumedSize: 5)";

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    private void featured() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("X-Api-Key", UUID.randomUUID().toString()) // a fresh bucket: never throttled
                .POST(HttpRequest.BodyPublishers.ofString(
                        json.writeValueAsString(Map.of("query", "{ featured { name } }"))))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).at("/data/featured").size()).isEqualTo(3);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void suggestsAssumedSizeFiveForFeaturedAfter200Requests() throws Exception {
        for (int i = 0; i < 199; i++) {
            featured();
        }
        assertThat(get("/actuator/qlyro/sdl").body()).doesNotContain(FEATURED_LINE); // 199 < min-samples

        featured();

        HttpResponse<String> sdl = get("/actuator/qlyro/sdl");
        assertThat(sdl.statusCode()).isEqualTo(200);
        assertThat(sdl.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("text/plain"));
        assertThat(sdl.body())
                .contains("# Query.featured: assumedSize 50 -> 5 (p95 3, max 3, 200 samples, OVER_ESTIMATING)\n"
                        + FEATURED_LINE + "\n");

        HttpResponse<String> advisor = get("/actuator/qlyro/advisor");
        assertThat(advisor.statusCode()).isEqualTo(200);
        JsonNode featured = null;
        for (JsonNode suggestion : json.readTree(advisor.body()).path("suggestions")) {
            if (suggestion.path("coordinate").asString().equals("Query.featured")) {
                featured = suggestion;
            }
        }
        assertThat(featured).isNotNull();
        assertThat(featured.path("samples").asLong()).isEqualTo(200);
        assertThat(featured.path("p95").asLong()).isEqualTo(3);
        assertThat(featured.path("currentSize").asLong()).isEqualTo(50);
        assertThat(featured.path("suggestedSize").asLong()).isEqualTo(5);
        assertThat(featured.path("flags").get(0).asString()).isEqualTo("OVER_ESTIMATING");

        assertThat(get("/actuator/qlyro").body()).contains("\"suggestedChanges\":1");
    }
}
