package io.github.tejes49.qlyro.core.calc;

import java.util.List;

/**
 * A field with {@code @listSize(requireOneSlicingArgument: true)} that did not receive exactly one
 * slicing argument (CLAUDE.md §6.4, §7.3).
 *
 * @param coordinate the field, {@code Type.field}
 * @param slicingArguments the slicing argument paths declared by {@code @listSize}
 * @param provided the paths that had a value (literal, variable or schema default)
 */
public record SlicingViolation(String coordinate, List<String> slicingArguments, List<String> provided) {

    /**
     * Copies the lists so the record is immutable.
     *
     * @param coordinate the field
     * @param slicingArguments declared slicing argument paths
     * @param provided paths that had a value
     */
    public SlicingViolation {
        slicingArguments = List.copyOf(slicingArguments);
        provided = List.copyOf(provided);
    }
}
