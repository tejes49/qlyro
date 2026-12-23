package io.github.tejes49.qlyro.core.advisor;

import graphql.language.AstPrinter;
import graphql.language.Value;
import graphql.schema.GraphQLArgument;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLTypeUtil;
import io.github.tejes49.qlyro.core.schema.CostModel;
import io.github.tejes49.qlyro.core.schema.ListSizeSpec;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Turns observed list sizes into {@code @listSize(assumedSize: …)} suggestions (CLAUDE.md §9 Phase 6).
 *
 * <p>For a coordinate with at least {@code minSamples} observations,
 * {@code suggested = niceRound(p95 × headroom)}. It is flagged {@link Suggestion.Flag#OVER_ESTIMATING}
 * when {@code suggested < current / 2} and {@link Suggestion.Flag#UNDER_ESTIMATING} when
 * {@code p95 > current}. Fields sized by slicing arguments only get the informational
 * requested-versus-returned ratio.
 */
public final class Advisor {

    /** Default minimum number of observations before a size is suggested. */
    public static final int DEFAULT_MIN_SAMPLES = 200;

    /** Default factor applied to the 95th percentile. */
    public static final double DEFAULT_HEADROOM = 1.25;

    private static final long[] STEPS = {10, 20, 25, 50};

    private final int minSamples;
    private final double headroom;

    /**
     * Creates an advisor.
     *
     * @param minSamples observations needed before a size is suggested, at least 1
     * @param headroom factor applied to the 95th percentile, at least 1
     */
    public Advisor(int minSamples, double headroom) {
        if (minSamples < 1) {
            throw new IllegalArgumentException("minSamples must be at least 1, got " + minSamples);
        }
        if (!(headroom >= 1) || Double.isInfinite(headroom)) {
            throw new IllegalArgumentException("headroom must be a finite number of at least 1, got " + headroom);
        }
        this.minSamples = minSamples;
        this.headroom = headroom;
    }

    /**
     * Returns the minimum number of observations before a size is suggested.
     *
     * @return the minimum
     */
    public int minSamples() {
        return minSamples;
    }

    /**
     * Returns the factor applied to the 95th percentile.
     *
     * @return the headroom
     */
    public double headroom() {
        return headroom;
    }

    /**
     * Rounds up to the next "nice" size: 1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, … Anything
     * at or below 1 (including 0) becomes 1.
     *
     * @param value the value
     * @return the smallest nice size that is at least {@code value}, at least 1
     */
    public static long niceRound(double value) {
        if (Double.isNaN(value) || value <= 1) {
            return 1;
        }
        if (value <= 2) {
            return 2;
        }
        if (value <= 5) {
            return 5;
        }
        long scale = 1;
        while (true) {
            for (long step : STEPS) {
                long candidate = step * scale;
                if (value <= candidate) {
                    return candidate;
                }
            }
            if (scale > Long.MAX_VALUE / 100) {
                return Long.MAX_VALUE;
            }
            scale *= 10;
        }
    }

    /**
     * Computes the suggestions for every coordinate the recorder has observations for.
     *
     * @param recorder the observations
     * @param model the current schema's cost model (current {@code @listSize} values)
     * @param defaultListSize {@code qlyro.default-list-size}
     * @return one suggestion per coordinate of the current schema, sorted by coordinate
     */
    public List<Suggestion> suggest(ListSizeRecorder recorder, CostModel model, int defaultListSize) {
        List<Suggestion> result = new ArrayList<>();
        for (Map.Entry<String, ListSizeRecorder.Sizes> entry : recorder.sizes().entrySet()) {
            String coordinate = entry.getKey();
            int dot = coordinate.indexOf('.');
            if (dot < 0
                    || !(model.schema().getType(coordinate.substring(0, dot)) instanceof GraphQLObjectType type)
                    || type.getFieldDefinition(coordinate.substring(dot + 1)) == null) {
                continue; // recorded against an earlier schema
            }
            Optional<ListSizeSpec> spec = model.listSize(coordinate.substring(0, dot), coordinate.substring(dot + 1));
            result.add(suggestion(coordinate, spec.orElse(null), entry.getValue(), defaultListSize));
        }
        return result;
    }

    private Suggestion suggestion(
            String coordinate, @Nullable ListSizeSpec spec, ListSizeRecorder.Sizes sizes, int defaultListSize) {
        Log2Histogram histogram = sizes.assumed();
        long samples = histogram.count();
        long p95 = histogram.p95();
        Suggestion.Source source;
        long current;
        if (spec != null && spec.assumedSize() != null) {
            source = Suggestion.Source.ASSUMED_SIZE;
            current = Math.max(0, spec.assumedSize());
        } else {
            source = Suggestion.Source.DEFAULT_LIST_SIZE;
            current = defaultListSize;
        }
        // assumedSize next to slicing arguments with requireOneSlicingArgument is a lint ERROR, so a
        // slicing field never gets an assumedSize suggestion unless the rule is off
        boolean slicing = spec != null && !spec.slicingArguments().isEmpty();
        boolean suggestible = !slicing || !spec.requireOneSlicingArgument();
        if (slicing && (samples == 0 || !suggestible)) {
            source = Suggestion.Source.SLICING_ARGUMENTS;
        }
        Long suggested = null;
        Set<Suggestion.Flag> flags = EnumSet.noneOf(Suggestion.Flag.class);
        if (suggestible && samples >= minSamples) {
            suggested = niceRound(p95 * headroom);
            if (suggested < current / 2.0) {
                flags.add(Suggestion.Flag.OVER_ESTIMATING);
            }
            if (p95 > current) {
                flags.add(Suggestion.Flag.UNDER_ESTIMATING);
            }
        }
        Suggestion.Slicing sliced = sizes.slicedSamples() == 0
                ? null
                : new Suggestion.Slicing(sizes.slicedSamples(), sizes.requestedTotal(), sizes.returnedTotal());
        return new Suggestion(
                coordinate,
                source,
                samples,
                histogram.p50(),
                p95,
                histogram.p99(),
                histogram.max(),
                current,
                suggested,
                flags,
                sliced);
    }

    /**
     * Renders the suggestions that change a size as SDL field definitions with the suggested
     * {@code @listSize}, ready to paste into the schema. Each line is preceded by a comment with the
     * evidence. Other {@code @listSize} arguments of the field are kept.
     *
     * @param suggestions from {@link #suggest}
     * @param model the cost model the suggestions were computed with
     * @return the text, ending with a newline
     */
    public String sdl(List<Suggestion> suggestions, CostModel model) {
        List<Suggestion> changes =
                suggestions.stream().filter(Suggestion::changesSize).toList();
        StringBuilder out = new StringBuilder();
        out.append("# QLYRO advisor: suggested @listSize values (p95 x ")
                .append(format(headroom))
                .append(", rounded up; at least ")
                .append(minSamples)
                .append(" observed lists per field)\n");
        if (changes.isEmpty()) {
            long waiting = suggestions.stream()
                    .filter(s -> s.suggestedSize() == null && s.source() != Suggestion.Source.SLICING_ARGUMENTS)
                    .count();
            out.append("# No changes to suggest");
            if (waiting > 0) {
                out.append(" yet: ")
                        .append(waiting)
                        .append(" field(s) still below ")
                        .append(minSamples);
                out.append(" samples");
            }
            return out.append(".\n").toString();
        }
        for (Suggestion suggestion : changes) {
            String coordinate = suggestion.coordinate();
            int dot = coordinate.indexOf('.');
            String type = coordinate.substring(0, dot);
            String fieldName = coordinate.substring(dot + 1);
            GraphQLObjectType objectType = (GraphQLObjectType) model.schema().getType(type);
            GraphQLFieldDefinition field = objectType == null ? null : objectType.getFieldDefinition(fieldName);
            if (field == null) {
                continue;
            }
            out.append("\n# ")
                    .append(coordinate)
                    .append(": ")
                    .append(
                            suggestion.source() == Suggestion.Source.ASSUMED_SIZE
                                    ? "assumedSize "
                                    : "default list size ")
                    .append(suggestion.currentSize())
                    .append(" -> ")
                    .append(suggestion.suggestedSize())
                    .append(" (p95 ")
                    .append(suggestion.p95())
                    .append(", max ")
                    .append(suggestion.max())
                    .append(", ")
                    .append(suggestion.samples())
                    .append(" samples");
            for (Suggestion.Flag flag : Suggestion.Flag.values()) {
                if (suggestion.flags().contains(flag)) {
                    out.append(", ").append(flag);
                }
            }
            out.append(")\n");
            out.append(fieldLine(field, model.listSize(type, fieldName).orElse(null), suggestion.suggestedSize()))
                    .append('\n');
        }
        return out.toString();
    }

    private static String fieldLine(GraphQLFieldDefinition field, @Nullable ListSizeSpec spec, Long assumedSize) {
        StringBuilder line = new StringBuilder(field.getName());
        if (!field.getArguments().isEmpty()) {
            line.append(
                    field.getArguments().stream().map(Advisor::argument).collect(Collectors.joining(", ", "(", ")")));
        }
        line.append(": ").append(GraphQLTypeUtil.simplePrint(field.getType()));
        List<String> arguments = new ArrayList<>();
        arguments.add("assumedSize: " + assumedSize);
        if (spec != null) {
            if (!spec.slicingArguments().isEmpty()) {
                arguments.add("slicingArguments: " + quoted(spec.slicingArguments()));
            }
            if (!spec.sizedFields().isEmpty()) {
                arguments.add("sizedFields: " + quoted(spec.sizedFields()));
            }
            if (!spec.slicingArguments().isEmpty() && !spec.requireOneSlicingArgument()) {
                arguments.add("requireOneSlicingArgument: false");
            }
        }
        return line.append(" @listSize(")
                .append(String.join(", ", arguments))
                .append(')')
                .toString();
    }

    private static String argument(GraphQLArgument argument) {
        String text = argument.getName() + ": " + GraphQLTypeUtil.simplePrint(argument.getType());
        if (argument.hasSetDefaultValue()
                && argument.getArgumentDefaultValue().isLiteral()
                && argument.getArgumentDefaultValue().getValue() instanceof Value<?> literal) {
            text += " = " + AstPrinter.printAst(literal);
        }
        return text;
    }

    private static String quoted(List<String> values) {
        return values.stream().map(v -> "\"" + v + "\"").collect(Collectors.joining(", ", "[", "]"));
    }

    private static String format(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%s", value);
    }
}
