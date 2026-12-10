package io.github.tejes49.qlyro.core.engine;

/** Keys QLYRO reads from and writes to the request's {@code GraphQLContext}. */
public final class QlyroContextKeys {

    /**
     * Read: the client's budget key, a {@code String} (put there by the Spring Boot starter or by the
     * application). When absent or blank, {@link #ANONYMOUS_CLIENT_KEY} is used.
     */
    public static final String CLIENT_KEY = "qlyro.clientKey";

    /** Written: the {@link QlyroReport} of the operation, after execution or rejection. */
    public static final String REPORT = "qlyro.report";

    /** The client key used when the context has none. */
    public static final String ANONYMOUS_CLIENT_KEY = "anonymous";

    private QlyroContextKeys() {}
}
