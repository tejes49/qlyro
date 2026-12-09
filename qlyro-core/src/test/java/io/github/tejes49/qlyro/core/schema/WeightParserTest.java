package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import graphql.language.BooleanValue;
import graphql.language.FloatValue;
import graphql.language.IntValue;
import graphql.language.StringValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WeightParserTest {

    private static final String COORDINATE = "Query.users";

    @Test
    void parsesIntLiteral() {
        assertThat(WeightParser.parse(IntValue.of(2), COORDINATE)).isEqualTo(2.0);
    }

    @Test
    void parsesFloatLiteral() {
        assertThat(WeightParser.parse(FloatValue.of(2.5), COORDINATE)).isEqualTo(2.5);
    }

    @Test
    void parsesNumericStringLiteral() {
        assertThat(WeightParser.parse(StringValue.of("2.0"), COORDINATE)).isEqualTo(2.0);
    }

    @Test
    void parsesNegativeNumericString() {
        assertThat(WeightParser.parse(StringValue.of("-3.0"), COORDINATE)).isEqualTo(-3.0);
    }

    @Test
    void rejectsNonNumericStringNamingTheCoordinate() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(StringValue.of("abc"), COORDINATE))
                .withMessageContaining(COORDINATE)
                .withMessageContaining("\"abc\"");
    }

    @Test
    void parsesJavaValuesFromProgrammaticSchemas() {
        assertThat(WeightParser.parse(5, COORDINATE)).isEqualTo(5.0);
        assertThat(WeightParser.parse(1.5d, COORDINATE)).isEqualTo(1.5);
        assertThat(WeightParser.parse(" 15.0 ", COORDINATE)).isEqualTo(15.0);
        assertThat(WeightParser.parse("1e2", COORDINATE)).isEqualTo(100.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "NaN", "Infinity", "-Infinity", "0x10", "2d", "2f", "1,5", "--1"})
    void rejectsNonDecimalStrings(String text) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(text, COORDINATE))
                .withMessageContaining(COORDINATE);
    }

    @Test
    void rejectsMissingAndNonNumericValues() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(null, COORDINATE))
                .withMessageContaining("missing")
                .withMessageContaining(COORDINATE);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(BooleanValue.of(true), COORDINATE))
                .withMessageContaining(COORDINATE);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(new Object(), COORDINATE))
                .withMessageContaining(COORDINATE);
    }

    @Test
    void rejectsValuesThatOverflowADouble() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(new IntValue(BigInteger.TEN.pow(400)), COORDINATE))
                .withMessageContaining(COORDINATE);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(new FloatValue(new BigDecimal("1e400")), COORDINATE))
                .withMessageContaining(COORDINATE);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> WeightParser.parse(Double.NaN, COORDINATE))
                .withMessageContaining(COORDINATE);
    }
}
