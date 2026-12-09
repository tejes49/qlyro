package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.schema.GraphQLSchema;
import io.github.tejes49.qlyro.core.schema.QlyroDirectives.Dialect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class QlyroDirectivesTest {

    @ParameterizedTest
    @EnumSource(Dialect.class)
    void classpathResourceMatchesTheSdlConstant(Dialect dialect) {
        assertThat(TestSchemas.read(dialect.resourcePath())).isEqualTo(dialect.sdl());
    }

    @Test
    void dialectsDifferOnlyInTheWeightType() {
        assertThat(QlyroDirectives.FEDERATION_SDL).contains("directive @cost(weight: Int!) on");
        assertThat(QlyroDirectives.IBM_SDL).contains("directive @cost(weight: String!) on");
        assertThat(QlyroDirectives.IBM_SDL.replace("weight: String!", "weight: Int!"))
                .isEqualTo(QlyroDirectives.FEDERATION_SDL);
    }

    @ParameterizedTest
    @EnumSource(Dialect.class)
    void declaresBothDirectivesWithTheSpecifiedLocationsAndDefaults(Dialect dialect) {
        GraphQLSchema schema = TestSchemas.build(TestSchemas.read(dialect.resourcePath()) + "type Query { x: Int }");
        assertThat(schema.getDirective(QlyroDirectives.COST).validLocations())
                .extracting(Enum::name)
                .containsExactlyInAnyOrder(
                        "ARGUMENT_DEFINITION",
                        "ENUM",
                        "FIELD_DEFINITION",
                        "INPUT_FIELD_DEFINITION",
                        "OBJECT",
                        "SCALAR");
        assertThat(schema.getDirective(QlyroDirectives.LIST_SIZE).validLocations())
                .extracting(Enum::name)
                .containsExactly("FIELD_DEFINITION");
        assertThat(schema.getDirective(QlyroDirectives.LIST_SIZE)
                        .getArgument(QlyroDirectives.REQUIRE_ONE_SLICING_ARGUMENT)
                        .hasSetDefaultValue())
                .isTrue();
    }
}
