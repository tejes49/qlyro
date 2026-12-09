package io.github.tejes49.qlyro.core.schema;

import graphql.language.FloatValue;
import graphql.language.IntValue;
import graphql.language.StringValue;
import graphql.language.Value;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Parses a {@code @cost} weight to a {@code double}, whichever dialect declared it (CLAUDE.md §6.2).
 *
 * <p>Accepted: GraphQL literals {@code IntValue}, {@code FloatValue} and numeric {@code StringValue}
 * (as found in schemas built from SDL), and the equivalent Java values {@link Number} and numeric
 * {@link String} (as found in programmatically built schemas). Negative weights are allowed. A
 * numeric string is a plain decimal number with an optional exponent: {@code "2"}, {@code "2.0"},
 * {@code "-3.0"}, {@code "1e3"}; {@code "NaN"}, {@code "Infinity"} and hexadecimal forms are rejected.
 */
public final class WeightParser {

    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");

    private WeightParser() {}

    /**
     * Parses a weight.
     *
     * @param value the weight as a GraphQL literal or Java value; {@code null} if missing
     * @param coordinate schema coordinate carrying the weight, used in the error message
     * @return the weight, always finite
     * @throws IllegalArgumentException if the value is missing, not numeric or not finite; the
     *     message names the coordinate
     */
    public static double parse(@Nullable Object value, String coordinate) {
        double weight;
        if (value instanceof IntValue intValue) {
            weight = intValue.getValue().doubleValue();
        } else if (value instanceof FloatValue floatValue) {
            weight = floatValue.getValue().doubleValue();
        } else if (value instanceof StringValue stringValue) {
            weight = parseString(stringValue.getValue(), coordinate);
        } else if (value instanceof Number number) {
            weight = number.doubleValue();
        } else if (value instanceof String string) {
            weight = parseString(string, coordinate);
        } else {
            throw invalid(value == null ? "a missing value" : describe(value), coordinate);
        }
        if (!Double.isFinite(weight)) {
            throw invalid(String.valueOf(value instanceof Value<?> v ? describe(v) : value), coordinate);
        }
        return weight;
    }

    private static double parseString(@Nullable String text, String coordinate) {
        if (text == null || !NUMBER.matcher(text.strip()).matches()) {
            throw invalid("\"" + text + "\"", coordinate);
        }
        return Double.parseDouble(text.strip());
    }

    private static String describe(Object value) {
        if (value instanceof StringValue s) {
            return "\"" + s.getValue() + "\"";
        }
        if (value instanceof IntValue i) {
            return i.getValue().toString();
        }
        if (value instanceof FloatValue f) {
            return f.getValue().toString();
        }
        return value instanceof Value<?> ? value.getClass().getSimpleName() : String.valueOf(value);
    }

    private static IllegalArgumentException invalid(String shown, String coordinate) {
        return new IllegalArgumentException(
                "Invalid @cost weight " + shown + " on " + coordinate + ": expected a finite number");
    }
}
