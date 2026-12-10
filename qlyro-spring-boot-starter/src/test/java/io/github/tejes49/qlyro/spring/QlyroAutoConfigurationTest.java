package io.github.tejes49.qlyro.spring;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.ExecutionResult;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.Mode;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.budget.NoopBudget;
import io.github.tejes49.qlyro.core.engine.QlyroInstrumentation;
import io.github.tejes49.qlyro.core.schema.QlyroDirectives;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import io.github.tejes49.qlyro.spring.web.QlyroWebGraphQlInterceptor;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlSourceBuilderCustomizer;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.graphql.execution.GraphQlSource;

class QlyroAutoConfigurationTest {

    private static final String HOME = """
            query Home {
              products(first: 10) {
                edges { node { name price { amount } stock reviews(first: 5) { rating author { name } } } }
                pageInfo { hasNextPage }
              }
            }
            """;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(QlyroAutoConfiguration.class, GraphQlAutoConfiguration.class));

    @Test
    void configuresQlyroByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(QlyroConfig.class);
            assertThat(context).hasSingleBean(QlyroInstrumentation.class);
            assertThat(context).hasSingleBean(QlyroWebGraphQlInterceptor.class);
            assertThat(context).hasSingleBean(QlyroSchemaLintRunner.class);
            assertThat(context).hasBean("qlyroDirectivesCustomizer");
            assertThat(context.getBean(CostBudget.class)).isSameAs(NoopBudget.INSTANCE);
            assertThat(context.getBean(QlyroConfig.class)).isEqualTo(QlyroConfig.defaults());
        });
    }

    @Test
    void instrumentationIsRegisteredWithTheGraphQlSourceAndDirectivesAreAdded() {
        runner.run(context -> {
            GraphQlSource source = context.getBean(GraphQlSource.class);
            assertThat(source.schema().getDirective(QlyroDirectives.COST)).isNotNull();
            assertThat(source.schema().getDirective(QlyroDirectives.LIST_SIZE)).isNotNull();
            assertThat(source.schema().getQueryType().getFieldDefinition("products"))
                    .isNotNull();

            ExecutionResult result = source.graphQl().execute(HOME);

            @SuppressWarnings("unchecked")
            Map<String, Object> cost =
                    (Map<String, Object>) result.getExtensions().get("cost");
            assertThat(cost).containsEntry("estimated", 162L).containsEntry("mode", "measure");
        });
    }

    @Test
    void ibmDialectRegistersAStringWeight() {
        runner.withPropertyValues(
                        "qlyro.schema.directive-dialect=ibm",
                        "spring.graphql.schema.locations=classpath:graphql-plain/")
                .run(context -> assertThat(context.getBean(GraphQlSource.class)
                                .schema()
                                .getDirective(QlyroDirectives.COST)
                                .getArgument(QlyroDirectives.WEIGHT)
                                .getType())
                        .hasToString("String!"));
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("qlyro.enabled=false", "spring.graphql.schema.locations=classpath:graphql-plain/")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(QlyroInstrumentation.class);
                    assertThat(context).doesNotHaveBean(QlyroConfig.class);
                    assertThat(context).doesNotHaveBean(GraphQlSourceBuilderCustomizer.class);
                    assertThat(context.getBean(GraphQlSource.class).schema().getDirective(QlyroDirectives.COST))
                            .isNull();
                });
    }

    @Test
    void backsOffWithoutSpringForGraphQl() {
        runner.withClassLoader(new FilteredClassLoader(GraphQlSource.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(QlyroInstrumentation.class);
            assertThat(context).doesNotHaveBean(QlyroProperties.class);
        });
    }

    @Test
    void directivesAreNotRegisteredWhenTheSchemaDeclaresThem() {
        runner.withPropertyValues(
                        "qlyro.schema.register-directives=false",
                        "spring.graphql.schema.locations=classpath:graphql-own-directives/")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("qlyroDirectivesCustomizer");
                    assertThat(context.getBean(GraphQlSource.class).schema().getDirective(QlyroDirectives.COST))
                            .isNotNull();
                });
    }

    @Test
    void registeringDirectivesTwiceFailsTheSchema() {
        runner.withPropertyValues("spring.graphql.schema.locations=classpath:graphql-own-directives/")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void applicationBeansWin() {
        CostBudget budget = new CostBudget() {
            @Override
            public BudgetDecision tryConsume(String clientKey, long points) {
                return BudgetDecision.consumed(0);
            }

            @Override
            public void refund(String clientKey, long points) {}

            @Override
            public Optional<BudgetSnapshot> snapshot(String clientKey) {
                return Optional.empty();
            }
        };
        QlyroInstrumentation instrumentation =
                new QlyroInstrumentation(QlyroConfig.defaults(), NoopBudget.INSTANCE, List.of());

        runner.withBean(CostBudget.class, () -> budget)
                .withBean(QlyroInstrumentation.class, () -> instrumentation)
                .run(context -> {
                    assertThat(context.getBean(CostBudget.class)).isSameAs(budget);
                    assertThat(context.getBean(QlyroInstrumentation.class)).isSameAs(instrumentation);
                });
    }

    @Test
    void lintErrorFailsStartupListingEveryError() {
        runner.withPropertyValues("spring.graphql.schema.locations=classpath:graphql-lint-error/")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("QLYRO schema lint found 2 error(s)")
                            .hasMessageContaining("[invalid-slicing-argument]")
                            .hasMessageContaining("Query.items")
                            .hasMessageContaining("[list-size-on-non-list]")
                            .hasMessageContaining("qlyro.lint.fail-on-error=false");
                });
    }

    @Test
    void lintErrorsCanBeLoggedInsteadOfFailing() {
        runner.withPropertyValues(
                        "qlyro.lint.fail-on-error=false",
                        "spring.graphql.schema.locations=classpath:graphql-lint-error/")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void unknownWeightOverrideFailsStartup() {
        runner.withPropertyValues("qlyro.weights.[Query.nope]=3")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("[unknown-weight-override]")
                        .hasMessageContaining("Query.nope"));
    }

    @Test
    void propertiesBindIncludingBracketWeightKeys() {
        runner.withPropertyValues(
                        "qlyro.mode=enforce",
                        "qlyro.cost-model=ibm",
                        "qlyro.max-operation-cost=500",
                        "qlyro.default-list-size=25",
                        "qlyro.base-cost.query=1",
                        "qlyro.base-cost.mutation=3",
                        "qlyro.base-cost.subscription=2",
                        "qlyro.weights.[Query.featured]=7",
                        "qlyro.weights.[Product]=2.5",
                        "qlyro.analysis.max-fields=100",
                        "qlyro.analysis.max-depth=12",
                        "qlyro.analysis.max-list-size=500",
                        "qlyro.skip-introspection=false",
                        "qlyro.response.extensions=false",
                        "qlyro.response.headers=false",
                        "qlyro.lint.fail-on-error=false",
                        "qlyro.metrics.operation-name-tag=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(QlyroConfig.class))
                            .isEqualTo(QlyroConfig.builder()
                                    .mode(Mode.ENFORCE)
                                    .costModel(CostModelKind.IBM)
                                    .maxOperationCost(500)
                                    .defaultListSize(25)
                                    .baseCostQuery(1)
                                    .baseCostMutation(3)
                                    .baseCostSubscription(2)
                                    .weights(WeightOverrides.of(Map.of("Query.featured", 7.0, "Product", 2.5)))
                                    .maxFields(100)
                                    .maxDepth(12)
                                    .maxListSize(500)
                                    .skipIntrospection(false)
                                    .responseExtensions(false)
                                    .build());
                    QlyroProperties properties = context.getBean(QlyroProperties.class);
                    assertThat(properties.getWeights()).containsOnlyKeys("Query.featured", "Product");
                    assertThat(properties.getResponse().isHeaders()).isFalse();
                    assertThat(properties.getLint().isFailOnError()).isFalse();
                    assertThat(properties.getMetrics().isOperationNameTag()).isTrue();
                    assertThat(properties.getMetrics().isEnabled()).isTrue();
                    assertThat(properties.isEnabled()).isTrue();
                    assertThat(properties.getSchema().isRegisterDirectives()).isTrue();
                });
    }

    @Test
    void yamlStyleBracketKeysKeepTheirCase() {
        runner.withPropertyValues("qlyro.weights[Product.stock]=9")
                .run(context -> assertThat(
                                context.getBean(QlyroProperties.class).getWeights())
                        .containsExactly(Map.entry("Product.stock", 9.0)));
    }
}
