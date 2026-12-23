package io.github.tejes49.qlyro.spring;

import graphql.schema.GraphQLSchema;
import io.github.tejes49.qlyro.core.schema.LintFinding;
import io.github.tejes49.qlyro.core.schema.LintSeverity;
import io.github.tejes49.qlyro.core.schema.SchemaCostLinter;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.graphql.execution.GraphQlSource;

/**
 * Lints the application's final schema (with QLYRO's directives and every schema file) once, at
 * startup: INFO and WARN findings are logged; ERRORs fail startup when {@code qlyro.lint.fail-on-error}
 * is {@code true}, and are logged otherwise.
 */
public class QlyroSchemaLintRunner implements SmartInitializingSingleton {

    private static final Logger LOG = LoggerFactory.getLogger(QlyroSchemaLintRunner.class);

    private final ObjectProvider<GraphQlSource> graphQlSource;
    private final WeightOverrides overrides;
    private final boolean failOnError;
    private volatile List<LintFinding> findings = List.of();

    /**
     * Creates the runner.
     *
     * @param graphQlSource the application's GraphQL source; nothing is linted without one
     * @param overrides configured weight overrides
     * @param failOnError whether lint ERRORs fail startup
     */
    public QlyroSchemaLintRunner(
            ObjectProvider<GraphQlSource> graphQlSource, WeightOverrides overrides, boolean failOnError) {
        this.graphQlSource = graphQlSource;
        this.overrides = overrides;
        this.failOnError = failOnError;
    }

    /**
     * Lints the schema.
     *
     * @throws IllegalStateException listing every ERROR, when {@code failOnError} is set
     */
    @Override
    public void afterSingletonsInstantiated() {
        GraphQlSource source = graphQlSource.getIfAvailable();
        if (source != null) {
            check(source.schema());
        }
    }

    /**
     * Lints one schema.
     *
     * @param schema the schema
     * @return the findings
     * @throws IllegalStateException listing every ERROR, when {@code failOnError} is set
     */
    public List<LintFinding> check(GraphQLSchema schema) {
        List<LintFinding> findings = SchemaCostLinter.lint(schema, overrides);
        this.findings = List.copyOf(findings);
        List<LintFinding> errors = findings.stream()
                .filter(finding -> finding.severity() == LintSeverity.ERROR)
                .toList();
        for (LintFinding finding : findings) {
            switch (finding.severity()) {
                case INFO -> LOG.info("QLYRO schema lint: {}", finding.message());
                case WARN -> LOG.warn("QLYRO schema lint: {}", finding);
                case ERROR -> {
                    if (!failOnError) {
                        LOG.error("QLYRO schema lint: {}", finding);
                    }
                }
            }
        }
        if (failOnError && !errors.isEmpty()) {
            throw new IllegalStateException(errors.stream()
                    .map(finding -> "  - " + finding)
                    .collect(Collectors.joining(
                            "\n",
                            "QLYRO schema lint found " + errors.size() + " error(s); fix the schema or set "
                                    + "qlyro.lint.fail-on-error=false:\n",
                            "")));
        }
        return findings;
    }

    /**
     * Returns the findings of the last lint (for the actuator endpoint).
     *
     * @return the findings, empty before the schema was linted
     */
    public List<LintFinding> findings() {
        return findings;
    }
}
