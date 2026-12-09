package io.github.tejes49.qlyro.core.schema;

import org.jspecify.annotations.Nullable;

/**
 * One finding of the {@link SchemaCostLinter}.
 *
 * @param severity how serious the finding is
 * @param code stable rule identifier, one of the {@code SchemaCostLinter} constants
 * @param coordinate schema coordinate the finding is about, or {@code null} for schema-wide findings
 * @param message human-readable explanation, naming the coordinate
 */
public record LintFinding(
        LintSeverity severity, String code, @Nullable String coordinate, String message) {

    @Override
    public String toString() {
        return severity + " [" + code + "] " + message;
    }
}
