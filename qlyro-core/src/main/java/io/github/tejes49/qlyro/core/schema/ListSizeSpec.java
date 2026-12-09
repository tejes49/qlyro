package io.github.tejes49.qlyro.core.schema;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code @listSize} directive applied to one field (CLAUDE.md §6.2, §6.4).
 *
 * @param assumedSize size to assume when no slicing argument gives one; {@code null} if not set
 * @param slicingArguments argument paths whose value gives the size, e.g. {@code "first"} or
 *     {@code "page.first"}; empty if not set
 * @param sizedFields direct children of the field whose size is the resolved size (connection
 *     pattern); empty if not set
 * @param requireOneSlicingArgument whether exactly one slicing argument must be supplied
 */
public record ListSizeSpec(
        @Nullable Integer assumedSize,
        List<String> slicingArguments,
        List<String> sizedFields,
        boolean requireOneSlicingArgument) {

    /**
     * Copies the lists so the spec is immutable.
     *
     * @param assumedSize size to assume, or {@code null}
     * @param slicingArguments slicing argument paths
     * @param sizedFields sized child fields
     * @param requireOneSlicingArgument whether exactly one slicing argument must be supplied
     */
    public ListSizeSpec {
        slicingArguments = List.copyOf(slicingArguments);
        sizedFields = List.copyOf(sizedFields);
    }

    /**
     * Creates a spec with {@code requireOneSlicingArgument = true}, the directive's default.
     *
     * @param assumedSize size to assume, or {@code null}
     * @param slicingArguments slicing argument paths
     * @param sizedFields sized child fields
     */
    public ListSizeSpec(@Nullable Integer assumedSize, List<String> slicingArguments, List<String> sizedFields) {
        this(assumedSize, slicingArguments, sizedFields, true);
    }

    /**
     * Tells whether the spec gives a size at all, through {@code assumedSize} or slicing arguments.
     * A spec with only {@code sizedFields} does not: it passes the size on to children.
     *
     * @return {@code true} if a size can be resolved without the default list size
     */
    public boolean hasSizeInformation() {
        return assumedSize != null || !slicingArguments.isEmpty();
    }
}
