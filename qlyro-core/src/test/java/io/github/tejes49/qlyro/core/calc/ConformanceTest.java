package io.github.tejes49.qlyro.core.calc;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.language.Document;
import graphql.normalized.ExecutableNormalizedOperation;
import graphql.parser.Parser;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.UnExecutableSchemaGenerator;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.CostModel;
import io.github.tejes49.qlyro.core.schema.CostModelFactory;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * CLAUDE.md §6.10: every directory under {@code conformance/} is one case. Expected values are
 * normative and must never be edited to make this test pass.
 */
class ConformanceTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    static Stream<Path> cases() throws IOException, URISyntaxException {
        Path root = Path.of(
                Objects.requireNonNull(ConformanceTest.class.getClassLoader().getResource("conformance"))
                        .toURI());
        try (Stream<Path> dirs = Files.list(root)) {
            return dirs.filter(Files::isDirectory).sorted().toList().stream();
        }
    }

    @Test
    void discoversAllEighteenCases() throws Exception {
        assertThat(cases()).hasSize(18);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    @SuppressWarnings("unchecked")
    void matchesTheExpectedCost(Path dir) throws IOException {
        Map<String, Object> expected =
                JSON.readValue(dir.resolve("expected.json").toFile(), Map.class);
        GraphQLSchema schema = UnExecutableSchemaGenerator.makeUnExecutableSchema(
                new SchemaParser().parse(Files.readString(dir.resolve("schema.graphqls"))));
        Document document = Parser.parse(Files.readString(dir.resolve("operation.graphql")));
        Map<String, Object> variables = Files.exists(dir.resolve("variables.json"))
                ? JSON.readValue(dir.resolve("variables.json").toFile(), Map.class)
                : Map.of();
        QlyroConfig config = QlyroConfig.builder()
                .costModel(CostModelKind.valueOf(((String) expected.get("model")).toUpperCase(Locale.ROOT)))
                .build();
        CostModel model = CostModelFactory.from(schema);
        ExecutableNormalizedOperation operation =
                NormalizedOperations.create(schema, document, null, variables, config);

        CostResult estimate = CostCalculator.estimate(operation, model, config);
        assertThat(estimate.total())
                .as("%s estimated", dir.getFileName())
                .isEqualTo(((Number) expected.get("estimated")).doubleValue());
        assertThat(estimate.slicingViolations()).isEmpty();

        if (expected.containsKey("actual")) {
            Map<String, Object> response =
                    JSON.readValue(dir.resolve("response.json").toFile(), Map.class);
            CostResult actual = CostCalculator.actual(operation, model, config, response.get("data"));
            assertThat(actual.total())
                    .as("%s actual", dir.getFileName())
                    .isEqualTo(((Number) expected.get("actual")).doubleValue());
        }
    }
}
