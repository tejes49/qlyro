package io.github.tejes49.qlyro.samples.bookstore;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The sample over HTTP: the {@code Home} query of CLAUDE.md §6.11 and its over-budget variant,
 * including the HTTP status Spring for GraphQL returns for a rejected operation (D-43).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BookstoreIT {

    private static final String HOME = """
            query Home {
              products(first: 10) {
                edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
                pageInfo { hasNextPage }
              }
            }
            """;

    private static final String HOME_100 = HOME.replace("products(first: 10)", "products(first: 100)");
    private static final String GRAPHQL_RESPONSE_JSON = "application/graphql-response+json";

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MeterRegistry registry;

    private HttpResponse<String> post(String query, String accept) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/graphql"))
                .header("Content-Type", "application/json")
                .header("Accept", accept)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("query", query))))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void homeIsEstimatedAt162AndMeasuredAt42() throws Exception {
        HttpResponse<String> response = post(HOME, "application/json");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Qlyro-Cost")).hasValue("162");
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("errors").isMissingNode()).isTrue();
        assertThat(body.at("/data/products/edges").size()).isEqualTo(4);
        JsonNode cost = body.at("/extensions/cost");
        assertThat(cost.path("model").asString()).isEqualTo("federation");
        assertThat(cost.path("mode").asString()).isEqualTo("enforce");
        assertThat(cost.path("estimated").asLong()).isEqualTo(162);
        assertThat(cost.path("actual").asLong()).isEqualTo(42);
        assertThat(cost.path("max").asLong()).isEqualTo(1000);
    }

    @Test
    void overBudgetQueryIsRejectedWithoutData() throws Exception {
        HttpResponse<String> response = post(HOME_100, "application/json");

        JsonNode body = json.readTree(response.body());
        assertThat(body.has("data")).isFalse();
        assertThat(body.path("errors").size()).isEqualTo(1);
        JsonNode error = body.path("errors").get(0);
        assertThat(error.path("message").asString()).isEqualTo("Operation cost 1602 exceeds the maximum of 1000.");
        assertThat(error.at("/extensions/code").asString()).isEqualTo("QLYRO_COST_LIMIT_EXCEEDED");
        assertThat(error.at("/extensions/estimatedCost").asLong()).isEqualTo(1602);
        assertThat(error.at("/extensions/maxCost").asLong()).isEqualTo(1000);
        assertThat(body.at("/extensions/cost/estimated").asLong()).isEqualTo(1602);
        assertThat(body.at("/extensions/cost").has("actual")).isFalse();
        assertThat(response.headers().firstValue("X-Qlyro-Cost")).hasValue("1602");
    }

    @Test
    void rejectedOperationIsHttp200UnderApplicationJson() throws Exception {
        HttpResponse<String> response = post(HOME_100, "application/json");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/json"));
    }

    @Test
    void rejectedOperationIsHttp400UnderGraphQlResponseJson() throws Exception {
        HttpResponse<String> response = post(HOME_100, GRAPHQL_RESPONSE_JSON);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith(GRAPHQL_RESPONSE_JSON));
        assertThat(json.readTree(response.body())
                        .at("/errors/0/extensions/code")
                        .asString())
                .isEqualTo("QLYRO_COST_LIMIT_EXCEEDED");
    }

    @Test
    void allowedOperationIsHttp200UnderGraphQlResponseJson() throws Exception {
        assertThat(post(HOME, GRAPHQL_RESPONSE_JSON).statusCode()).isEqualTo(200);
    }

    @Test
    void homeRecordsOneEstimateOf162() throws Exception {
        DistributionSummary before = registry.find("qlyro.cost.estimated")
                .tag("operation.type", "query")
                .tag("outcome", "allowed")
                .summary();
        long countBefore = before == null ? 0 : before.count();
        double totalBefore = before == null ? 0 : before.totalAmount();

        post(HOME, "application/json");

        DistributionSummary estimated = registry.get("qlyro.cost.estimated")
                .tag("operation.type", "query")
                .tag("outcome", "allowed")
                .summary();
        assertThat(estimated.count() - countBefore).isEqualTo(1);
        assertThat(estimated.totalAmount() - totalBefore).isEqualTo(162);
    }
}
