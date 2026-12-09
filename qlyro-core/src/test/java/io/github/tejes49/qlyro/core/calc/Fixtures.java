package io.github.tejes49.qlyro.core.calc;

import graphql.normalized.ExecutableNormalizedOperation;
import graphql.parser.Parser;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.UnExecutableSchemaGenerator;
import io.github.tejes49.qlyro.core.CostModelKind;
import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.schema.CostModel;
import io.github.tejes49.qlyro.core.schema.CostModelFactory;
import io.github.tejes49.qlyro.core.schema.QlyroDirectives;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Builds schemas, operations and costs for calculator tests. */
final class Fixtures {

    static final QlyroConfig FEDERATION = QlyroConfig.defaults();
    static final QlyroConfig IBM =
            QlyroConfig.builder().costModel(CostModelKind.IBM).build();

    private Fixtures() {}

    static GraphQLSchema schema(String sdl) {
        return UnExecutableSchemaGenerator.makeUnExecutableSchema(
                new SchemaParser().parse(QlyroDirectives.FEDERATION_SDL + "\n" + sdl));
    }

    /** A schema, its model and a config, able to normalize and price operations. */
    record Priced(GraphQLSchema schema, CostModel model, QlyroConfig config) {

        static Priced of(String sdl, QlyroConfig config) {
            GraphQLSchema schema = Fixtures.schema(sdl);
            return new Priced(schema, CostModelFactory.from(schema, config.weights()), config);
        }

        Priced with(QlyroConfig other) {
            return new Priced(schema, model, other);
        }

        ExecutableNormalizedOperation normalize(String operation, Map<String, Object> variables) {
            return NormalizedOperations.create(schema, Parser.parse(operation), null, variables, config);
        }

        CostResult estimate(String operation) {
            return estimate(operation, Map.of());
        }

        CostResult estimate(String operation, Map<String, Object> variables) {
            return CostCalculator.estimate(normalize(operation, variables), model, config, true);
        }

        CostResult actual(String operation, @Nullable Object data) {
            return CostCalculator.actual(normalize(operation, Map.of()), model, config, data, true);
        }
    }
}
