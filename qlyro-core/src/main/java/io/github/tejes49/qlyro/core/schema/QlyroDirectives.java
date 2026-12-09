package io.github.tejes49.qlyro.core.schema;

/**
 * SDL definitions of the {@code @cost} and {@code @listSize} directives (CLAUDE.md §6.2).
 *
 * <p>The same text is available on the classpath as {@link Dialect#resourcePath()}. Whichever
 * dialect a schema declares, QLYRO reads {@code Int}, {@code Float} and numeric {@code String}
 * weights (see {@link WeightParser}).
 */
public final class QlyroDirectives {

    /** Name of the cost directive: {@value}. */
    public static final String COST = "cost";

    /** Name of the list-size directive: {@value}. */
    public static final String LIST_SIZE = "listSize";

    /** {@code @cost} argument holding the weight: {@value}. */
    public static final String WEIGHT = "weight";

    /** {@code @listSize} argument: {@value}. */
    public static final String ASSUMED_SIZE = "assumedSize";

    /** {@code @listSize} argument: {@value}. */
    public static final String SLICING_ARGUMENTS = "slicingArguments";

    /** {@code @listSize} argument: {@value}. */
    public static final String SIZED_FIELDS = "sizedFields";

    /** {@code @listSize} argument: {@value}. */
    public static final String REQUIRE_ONE_SLICING_ARGUMENT = "requireOneSlicingArgument";

    /** Apollo Federation 2.9 dialect: {@code @cost(weight: Int!)}. The default. */
    public static final String FEDERATION_SDL = """
            directive @cost(weight: Int!) on
                ARGUMENT_DEFINITION | ENUM | FIELD_DEFINITION | INPUT_FIELD_DEFINITION | OBJECT | SCALAR

            directive @listSize(
              assumedSize: Int
              slicingArguments: [String!]
              sizedFields: [String!]
              requireOneSlicingArgument: Boolean = true
            ) on FIELD_DEFINITION
            """;

    /** IBM GraphQL Cost Directive dialect: {@code @cost(weight: String!)}. */
    public static final String IBM_SDL = FEDERATION_SDL.replace("weight: Int!", "weight: String!");

    /** The two directive dialects QLYRO can register. */
    public enum Dialect {
        /** {@code @cost(weight: Int!)}, matching Apollo Federation 2.9. */
        FEDERATION(FEDERATION_SDL, "META-INF/qlyro/directives-federation.graphqls"),

        /** {@code @cost(weight: String!)}, matching the IBM Cost Directive spec. */
        IBM(IBM_SDL, "META-INF/qlyro/directives-ibm.graphqls");

        private final String sdl;
        private final String resourcePath;

        Dialect(String sdl, String resourcePath) {
            this.sdl = sdl;
            this.resourcePath = resourcePath;
        }

        /**
         * Returns the SDL text declaring both directives in this dialect.
         *
         * @return directive definitions, ready to add to a schema
         */
        public String sdl() {
            return sdl;
        }

        /**
         * Returns the classpath location of the same SDL text.
         *
         * @return a resource path without a leading slash
         */
        public String resourcePath() {
            return resourcePath;
        }
    }

    private QlyroDirectives() {}
}
