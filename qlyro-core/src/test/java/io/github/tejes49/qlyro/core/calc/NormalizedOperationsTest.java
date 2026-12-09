package io.github.tejes49.qlyro.core.calc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import graphql.execution.AbortExecutionException;
import graphql.execution.CoercedVariables;
import graphql.language.Document;
import graphql.language.FragmentDefinition;
import graphql.language.OperationDefinition;
import graphql.normalized.ExecutableNormalizedOperation;
import graphql.parser.Parser;
import graphql.schema.GraphQLSchema;
import io.github.tejes49.qlyro.core.QlyroConfig;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class NormalizedOperationsTest {

    private final GraphQLSchema schema =
            Fixtures.schema("type Item { id: ID }  type Query { items(first: Int = 20): [Item] }");

    @Test
    void coercedVariablesOverloadMatchesTheExecutionPath() {
        Document document = Parser.parse("query Q($n: Int) { ...F } fragment F on Query { items(first: $n) { id } }");
        OperationDefinition operation =
                document.getDefinitionsOfType(OperationDefinition.class).get(0);
        Map<String, FragmentDefinition> fragments = document.getDefinitionsOfType(FragmentDefinition.class).stream()
                .collect(Collectors.toMap(FragmentDefinition::getName, Function.identity()));

        ExecutableNormalizedOperation normalized = NormalizedOperations.create(
                schema, operation, fragments, CoercedVariables.of(Map.of("n", 3)), QlyroConfig.defaults());

        assertThat(normalized.getOperationName()).isEqualTo("Q");
        assertThat(normalized.getTopLevelFields()).singleElement().satisfies(field -> {
            assertThat(field.getResolvedArguments()).containsEntry("first", 3);
            assertThat(field.getChildren()).extracting(f -> f.getName()).containsExactly("id");
        });
    }

    @Test
    void rawVariablesOverloadSelectsTheNamedOperation() {
        Document document = Parser.parse("query A { items { id } } query B($n: Int) { items(first: $n) { id } }");

        ExecutableNormalizedOperation normalized =
                NormalizedOperations.create(schema, document, "B", Map.of("n", 4), QlyroConfig.defaults());

        assertThat(normalized.getOperationName()).isEqualTo("B");
        assertThat(normalized.getTopLevelFields().get(0).getResolvedArguments()).containsEntry("first", 4);
    }

    @Test
    void limitsComeFromTheConfig() {
        QlyroConfig config = QlyroConfig.builder().maxFields(7).maxDepth(9).build();

        assertThat(NormalizedOperations.options(config).getMaxFieldsCount()).isEqualTo(7);
        assertThat(NormalizedOperations.options(config).getMaxChildrenDepth()).isEqualTo(9);
    }

    @Test
    void unrecognisedLimitMessageStillReportsTheConfiguredLimitWithoutAValue() {
        QlyroConfig config = QlyroConfig.builder().maxFields(7).maxDepth(9).build();

        // aborts even with the depth limit lifted: the field limit
        assertThatThrownBy(() -> NormalizedOperations.limited(config, options -> {
                    throw new AbortExecutionException("Computer says no");
                }))
                .isInstanceOfSatisfying(AnalysisLimitExceededException.class, e -> {
                    assertThat(e.limit()).isEqualTo(AnalysisLimitExceededException.Limit.MAX_FIELDS);
                    assertThat(e.max()).isEqualTo(7);
                    assertThat(e.value()).isNull();
                    assertThat(e).hasMessage("Operation field count exceeds the maximum of 7.");
                    assertThat(e.getCause()).hasMessage("Computer says no");
                });
    }

    @Test
    void unrecognisedLimitMessageThatPassesWithoutTheDepthLimitIsTheDepthLimit() {
        QlyroConfig config = QlyroConfig.builder().maxFields(7).maxDepth(9).build();
        ExecutableNormalizedOperation ok = NormalizedOperations.create(
                schema, Parser.parse("{ items { id } }"), null, Map.of(), QlyroConfig.defaults());

        assertThatThrownBy(() -> NormalizedOperations.limited(config, options -> {
                    if (options.getMaxChildrenDepth() != Integer.MAX_VALUE) {
                        throw new AbortExecutionException("Computer says no");
                    }
                    return ok;
                }))
                .isInstanceOfSatisfying(AnalysisLimitExceededException.class, e -> {
                    assertThat(e.limit()).isEqualTo(AnalysisLimitExceededException.Limit.MAX_DEPTH);
                    assertThat(e.max()).isEqualTo(9);
                    assertThat(e.value()).isNull();
                    assertThat(e).hasMessage("Operation depth exceeds the maximum of 9.");
                });
    }

    @Test
    void rewordedLimitMessageIsClassifiedByItsWording() {
        QlyroConfig config = QlyroConfig.builder().maxFields(7).maxDepth(9).build();

        assertThatThrownBy(() -> NormalizedOperations.limited(config, options -> {
                    throw new AbortExecutionException("Query depth limit reached (over 9)");
                }))
                .isInstanceOfSatisfying(AnalysisLimitExceededException.class, e -> {
                    assertThat(e.limit()).isEqualTo(AnalysisLimitExceededException.Limit.MAX_DEPTH);
                    assertThat(e.max()).isEqualTo(9);
                    assertThat(e.value()).isNull();
                });
    }
}
