package io.github.tejes49.qlyro.spring.actuator;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionInput;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.TestBookstore;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

class QlyroEndpointTest {

    private static final String HOME = """
            query Home {
              products(first: 10) {
                edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
                pageInfo { hasNextPage }
              }
            }
            """;

    private static final JsonMapper JSON =
            JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class,
                    GraphQlAutoConfiguration.class,
                    EndpointAutoConfiguration.class,
                    QlyroEndpointAutoConfiguration.class))
            .withBean(RuntimeWiringConfigurer.class, () -> TestBookstore.wiring(new AtomicInteger()));

    private final ApplicationContextRunner exposedByDefault =
            runner.withPropertyValues("management.endpoints.web.exposure.include=qlyro");

    private final ApplicationContextRunner exposed = exposedByDefault.withPropertyValues("qlyro.advisor.enabled=true");

    private static void execute(AssertableApplicationContext context, String query, int times) {
        for (int i = 0; i < times; i++) {
            context.getBean(GraphQlSource.class)
                    .graphQl()
                    .execute(ExecutionInput.newExecutionInput(query).build());
        }
    }

    private static String json(Object value) {
        return JSON.writeValueAsString(value).replace("\r\n", "\n");
    }

    @Test
    void isNotExposedByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(QlyroEndpoint.class);
        });
    }

    @Test
    void isAbsentWithoutActuator() {
        exposedByDefault
                .withClassLoader(new FilteredClassLoader(Endpoint.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(QlyroEndpoint.class);
                });
    }

    @Test
    void summarisesConfigurationLintAndCostDeltas() {
        exposed.withPropertyValues("qlyro.mode=enforce", "qlyro.advisor.min-samples=2")
                .run(context -> {
                    execute(context, HOME, 1);
                    execute(context, "{ featured { name } }", 2);

                    QlyroEndpoint endpoint = context.getBean(QlyroEndpoint.class);

                    assertThat(json(endpoint.summary())).isEqualTo("""
                                    {
                                      "config" : {
                                        "mode" : "enforce",
                                        "costModel" : "federation",
                                        "maxOperationCost" : 1000,
                                        "defaultListSize" : 50,
                                        "baseCost" : {
                                          "query" : 0.0,
                                          "mutation" : 10.0,
                                          "subscription" : 0.0
                                        },
                                        "analysis" : {
                                          "maxFields" : 10000,
                                          "maxDepth" : 30,
                                          "maxListSize" : 100000
                                        },
                                        "weightOverrides" : 0,
                                        "skipIntrospection" : true,
                                        "responseExtensions" : true,
                                        "budget" : {
                                          "enabled" : false
                                        },
                                        "advisor" : {
                                          "enabled" : true,
                                          "minSamples" : 2,
                                          "headroom" : 1.25,
                                          "logInterval" : "off"
                                        }
                                      },
                                      "lint" : [ {
                                        "severity" : "INFO",
                                        "code" : "priced-coordinates",
                                        "message" : "4 schema coordinates priced (@cost: 1, @listSize: 3, weight overrides: 0)"
                                      } ],
                                      "advisor" : {
                                        "enabled" : true,
                                        "operations" : 3,
                                        "listFields" : 3,
                                        "suggestedChanges" : 1
                                      },
                                      "costDeltas" : [ {
                                        "coordinate" : "ProductConnection.edges",
                                        "operations" : 1,
                                        "estimated" : 160.0,
                                        "actual" : 40.0,
                                        "delta" : 120.0
                                      }, {
                                        "coordinate" : "Query.products",
                                        "operations" : 1,
                                        "estimated" : 162.0,
                                        "actual" : 42.0,
                                        "delta" : 120.0
                                      }, {
                                        "coordinate" : "ProductEdge.node",
                                        "operations" : 1,
                                        "estimated" : 150.0,
                                        "actual" : 36.0,
                                        "delta" : 114.0
                                      }, {
                                        "coordinate" : "Query.featured",
                                        "operations" : 2,
                                        "estimated" : 100.0,
                                        "actual" : 8.0,
                                        "delta" : 92.0
                                      }, {
                                        "coordinate" : "Product.reviews",
                                        "operations" : 1,
                                        "estimated" : 100.0,
                                        "actual" : 16.0,
                                        "delta" : 84.0
                                      }, {
                                        "coordinate" : "Review.author",
                                        "operations" : 1,
                                        "estimated" : 50.0,
                                        "actual" : 8.0,
                                        "delta" : 42.0
                                      }, {
                                        "coordinate" : "Product.stock",
                                        "operations" : 1,
                                        "estimated" : 30.0,
                                        "actual" : 12.0,
                                        "delta" : 18.0
                                      }, {
                                        "coordinate" : "Product.price",
                                        "operations" : 1,
                                        "estimated" : 10.0,
                                        "actual" : 4.0,
                                        "delta" : 6.0
                                      }, {
                                        "coordinate" : "Money.amount",
                                        "operations" : 1,
                                        "estimated" : 0.0,
                                        "actual" : 0.0,
                                        "delta" : 0.0
                                      }, {
                                        "coordinate" : "PageInfo.hasNextPage",
                                        "operations" : 1,
                                        "estimated" : 0.0,
                                        "actual" : 0.0,
                                        "delta" : 0.0
                                      }, {
                                        "coordinate" : "Product.name",
                                        "operations" : 3,
                                        "estimated" : 0.0,
                                        "actual" : 0.0,
                                        "delta" : 0.0
                                      }, {
                                        "coordinate" : "ProductConnection.pageInfo",
                                        "operations" : 1,
                                        "estimated" : 1.0,
                                        "actual" : 1.0,
                                        "delta" : 0.0
                                      }, {
                                        "coordinate" : "Review.rating",
                                        "operations" : 1,
                                        "estimated" : 0.0,
                                        "actual" : 0.0,
                                        "delta" : 0.0
                                      }, {
                                        "coordinate" : "User.name",
                                        "operations" : 1,
                                        "estimated" : 0.0,
                                        "actual" : 0.0,
                                        "delta" : 0.0
                                      } ]
                                    }""");
                });
    }

    @Test
    void reportsSuggestionsAsJsonAndSdl() {
        exposed.withPropertyValues("qlyro.advisor.min-samples=2").run(context -> {
            execute(context, HOME, 1);
            execute(context, "{ featured { name } }", 2);

            QlyroEndpoint endpoint = context.getBean(QlyroEndpoint.class);

            WebEndpointResponse<Object> advisor = endpoint.part("advisor");
            assertThat(advisor.getContentType()).isEqualTo(MimeTypeUtils.APPLICATION_JSON);
            assertThat(json(advisor.getBody())).isEqualTo("""
                            {
                              "enabled" : true,
                              "minSamples" : 2,
                              "headroom" : 1.25,
                              "defaultListSize" : 50,
                              "operations" : 3,
                              "suggestions" : [ {
                                "coordinate" : "Product.reviews",
                                "source" : "SLICING_ARGUMENTS",
                                "samples" : 0,
                                "flags" : [ ],
                                "slicing" : {
                                  "samples" : 4,
                                  "requested" : 20,
                                  "returned" : 8,
                                  "returnedRatio" : 0.4
                                }
                              }, {
                                "coordinate" : "Query.featured",
                                "source" : "ASSUMED_SIZE",
                                "samples" : 2,
                                "p50" : 7,
                                "p95" : 7,
                                "p99" : 7,
                                "max" : 4,
                                "currentSize" : 50,
                                "suggestedSize" : 10,
                                "flags" : [ "OVER_ESTIMATING" ]
                              }, {
                                "coordinate" : "Query.products",
                                "source" : "SLICING_ARGUMENTS",
                                "samples" : 0,
                                "flags" : [ ],
                                "slicing" : {
                                  "samples" : 1,
                                  "requested" : 10,
                                  "returned" : 4,
                                  "returnedRatio" : 0.4
                                }
                              } ]
                            }""");

            WebEndpointResponse<Object> sdl = endpoint.part("sdl");
            assertThat(sdl.getContentType()).isEqualTo(MimeTypeUtils.TEXT_PLAIN);
            assertThat(sdl.getBody()).isEqualTo("""
                            # QLYRO advisor: suggested @listSize values (p95 x 1.25, rounded up; at least 2 observed lists per field)

                            # Query.featured: assumedSize 50 -> 10 (p95 7, max 4, 2 samples, OVER_ESTIMATING)
                            featured: [Product!]! @listSize(assumedSize: 10)
                            """);

            assertThat(endpoint.part("other").getStatus()).isEqualTo(WebEndpointResponse.STATUS_NOT_FOUND);
        });
    }

    @Test
    void reportsTheAdvisorAsDisabledByDefault() {
        exposedByDefault.run(context -> {
            execute(context, HOME, 1);
            QlyroEndpoint endpoint = context.getBean(QlyroEndpoint.class);

            assertThat(json(endpoint.summary())).contains("\"enabled\" : false,\n      \"minSamples\" : 200");
            assertThat(json(endpoint.part("advisor").getBody())).isEqualTo("{\n  \"enabled\" : false\n}");
        });
    }

    @Test
    void reportsADisabledAdvisor() {
        exposedByDefault
                .withPropertyValues("qlyro.advisor.enabled=false", "qlyro.budget.enabled=true")
                .run(context -> {
                    execute(context, HOME, 1);
                    QlyroEndpoint endpoint = context.getBean(QlyroEndpoint.class);

                    String summary = json(endpoint.summary());
                    assertThat(summary)
                            .contains("\"store\" : \"local\"", "\"capacity\" : 1000", "\"restoreRate\" : 50")
                            .contains("\"clientKey\" : \"header:X-Api-Key\"")
                            .contains("\"advisor\" : {\n    \"enabled\" : false\n  },\n  \"costDeltas\" : [ ]");
                    assertThat(json(endpoint.part("advisor").getBody())).isEqualTo("{\n  \"enabled\" : false\n}");
                    assertThat(endpoint.part("sdl").getBody())
                            .isEqualTo(
                                    "# QLYRO advisor is disabled; set qlyro.advisor.enabled=true to record observed list sizes.\n");
                });
    }
}
