package io.github.tejes49.qlyro.samples.bookstore;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Per-client points budgets over HTTP (CLAUDE.md §7.5, §7.6): capacity 1000, 50 points/s, keyed by
 * {@code X-Api-Key}. Each test uses its own key, so buckets do not interfere.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BudgetIT {

    private static final String HOME = """
            query Home {
              products(first: 10) {
                edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
                pageInfo { hasNextPage }
              }
            }
            """;

    private static final Pattern RATE_LIMIT = Pattern.compile("\"qlyro\";a=(\\d+);w=(\\d+)(;c=(\\d+))?");

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    private HttpResponse<String> home(String apiKey) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("X-Api-Key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("query", HOME))))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static Matcher rateLimit(HttpResponse<String> response) {
        Matcher matcher =
                RATE_LIMIT.matcher(response.headers().firstValue("RateLimit").orElseThrow());
        assertThat(matcher.matches()).isTrue();
        return matcher;
    }

    @Test
    void homeIsChargedToTheApiKeysBucketAndReportedInHeaders() throws Exception {
        String key = UUID.randomUUID().toString();

        HttpResponse<String> response = home(key);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Qlyro-Cost")).hasValue("162");
        assertThat(response.headers().firstValue("RateLimit-Policy")).hasValue("\"qlyro\";q=1000;w=20");
        assertThat(response.headers().firstValue("Retry-After")).isEmpty();
        Matcher limit = rateLimit(response);
        long remaining = Long.parseLong(limit.group(1));
        assertThat(remaining).isBetween(958L, 1000L); // 1000 − 162 + 120, plus any refill meanwhile
        assertThat(limit.group(4)).isEqualTo("42");
        JsonNode budget = json.readTree(response.body()).at("/extensions/cost/budget");
        assertThat(budget.path("capacity").asLong()).isEqualTo(1000);
        assertThat(budget.path("remaining").asLong()).isEqualTo(remaining);
        assertThat(budget.path("restoreRate").asLong()).isEqualTo(50);
    }

    @Test
    void anExhaustedBucketIsThrottledWithRetryAfterAndOtherKeysAreNot() throws Exception {
        String key = UUID.randomUUID().toString();

        HttpResponse<String> throttled = null;
        for (int i = 0; i < 200 && throttled == null; i++) {
            HttpResponse<String> response = home(key);
            if (response.body().contains("QLYRO_THROTTLED")) {
                throttled = response;
            }
        }

        assertThat(throttled).as("throttled within 200 requests").isNotNull();
        assertThat(throttled.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(throttled.body());
        assertThat(body.path("data").isNull() || body.path("data").isMissingNode())
                .isTrue();
        JsonNode extensions = body.at("/errors/0/extensions");
        assertThat(extensions.path("code").asString()).isEqualTo("QLYRO_THROTTLED");
        assertThat(extensions.path("requestedCost").asLong()).isEqualTo(162);
        long remaining = extensions.path("remaining").asLong();
        assertThat(remaining).isLessThan(162);
        long retryAfter = extensions.path("retryAfterSeconds").asLong();
        assertThat(retryAfter).isPositive();
        assertThat(throttled.headers().firstValue("Retry-After")).hasValue(String.valueOf(retryAfter));
        assertThat(throttled.headers().firstValue("X-Qlyro-Cost")).hasValue("162");
        Matcher limit = rateLimit(throttled);
        assertThat(Long.parseLong(limit.group(1))).isLessThan(162);
        assertThat(limit.group(3)).isNull(); // nothing charged

        assertThat(home(UUID.randomUUID().toString()).body()).doesNotContain("QLYRO_THROTTLED");
    }
}
