package io.github.tejes49.qlyro.core.schema;

/** Severity of a {@link LintFinding}. */
public enum LintSeverity {
    /** The schema cannot be priced as written; by default this fails startup. */
    ERROR,

    /** The schema is priced, but probably not as intended. */
    WARN,

    /** Informational summary. */
    INFO
}
