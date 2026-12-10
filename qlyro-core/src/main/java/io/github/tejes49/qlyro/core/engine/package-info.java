/**
 * The graphql-java integration: {@link io.github.tejes49.qlyro.core.engine.QlyroInstrumentation}
 * prices each operation before any resolver runs, applies the checks of CLAUDE.md §7.2, and measures
 * the actual cost after execution.
 */
@NullMarked
package io.github.tejes49.qlyro.core.engine;

import org.jspecify.annotations.NullMarked;
