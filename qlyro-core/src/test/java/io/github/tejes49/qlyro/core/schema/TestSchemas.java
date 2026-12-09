package io.github.tejes49.qlyro.core.schema;

import graphql.schema.GraphQLSchema;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.UnExecutableSchemaGenerator;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Builds test schemas from SDL (no runtime wiring needed). */
final class TestSchemas {

    private TestSchemas() {}

    /** Schema from SDL, with the federation-dialect directives ({@code weight: Int!}) prepended. */
    static GraphQLSchema federation(String sdl) {
        return build(QlyroDirectives.FEDERATION_SDL + "\n" + sdl);
    }

    /** Schema from SDL, with the IBM-dialect directives ({@code weight: String!}) prepended. */
    static GraphQLSchema ibm(String sdl) {
        return build(QlyroDirectives.IBM_SDL + "\n" + sdl);
    }

    /** Schema from a classpath resource that declares its own directives. */
    static GraphQLSchema resource(String path) {
        return build(read(path));
    }

    static String read(String path) {
        try (InputStream in =
                Objects.requireNonNull(TestSchemas.class.getClassLoader().getResourceAsStream(path), path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Schema from complete SDL. */
    static GraphQLSchema build(String sdl) {
        return UnExecutableSchemaGenerator.makeUnExecutableSchema(new SchemaParser().parse(sdl));
    }
}
