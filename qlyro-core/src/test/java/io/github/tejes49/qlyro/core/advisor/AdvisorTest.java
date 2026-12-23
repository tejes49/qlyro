package io.github.tejes49.qlyro.core.advisor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.UnExecutableSchemaGenerator;
import io.github.tejes49.qlyro.core.advisor.Suggestion.Flag;
import io.github.tejes49.qlyro.core.advisor.Suggestion.Source;
import io.github.tejes49.qlyro.core.schema.CostModel;
import io.github.tejes49.qlyro.core.schema.CostModelFactory;
import io.github.tejes49.qlyro.core.schema.QlyroDirectives;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AdvisorTest {

    private static final String SDL = """
            type Query {
              featured: [Product!]! @listSize(assumedSize: 50)
              all: [Product!]!
              products(first: Int = 20): ProductConnection!
                @listSize(slicingArguments: ["first"], sizedFields: ["edges"])
              strict(first: Int): [Product!]! @listSize(slicingArguments: ["first"])
              search(first: Int, last: Int): [Product!]!
                @listSize(slicingArguments: ["first", "last"], requireOneSlicingArgument: false)
              page(size: Int = 10, tag: String = "new"): [Product!]! @listSize(assumedSize: 10)
            }
            type ProductConnection { edges: [Product!]! }
            type Product { name: String! }
            """;

    private final CostModel model = CostModelFactory.from(
            UnExecutableSchemaGenerator.makeUnExecutableSchema(
                    new SchemaParser().parse(QlyroDirectives.FEDERATION_SDL + "\n" + SDL)),
            WeightOverrides.of(Map.of()));
    private final ListSizeRecorder recorder = new ListSizeRecorder();
    private final Advisor advisor = new Advisor(200, 1.25);

    private void assumed(String coordinate, int samples, long length) {
        for (int i = 0; i < samples; i++) {
            recorder.recordAssumed(coordinate, length);
        }
    }

    private Suggestion suggestion(String coordinate) {
        return advisor.suggest(recorder, model, 50).stream()
                .filter(s -> s.coordinate().equals(coordinate))
                .findFirst()
                .orElseThrow();
    }

    @ParameterizedTest
    @CsvSource({
        "0, 1",
        "0.5, 1",
        "1, 1",
        "1.01, 2",
        "2, 2",
        "3.75, 5",
        "5, 5",
        "5.1, 10",
        "10, 10",
        "11, 20",
        "20, 20",
        "21, 25",
        "25, 25",
        "26, 50",
        "50, 50",
        "51, 100",
        "100, 100",
        "101, 200",
        "201, 250",
        "250, 250",
        "251, 500",
        "501, 1000",
        "1001, 2000",
        "2001, 2500",
        "2501, 5000",
        "158.75, 200",
        "-3, 1",
        "NaN, 1"
    })
    void roundsUpToNiceSizes(double value, long nice) {
        assertThat(Advisor.niceRound(value)).isEqualTo(nice);
    }

    @Test
    void niceRoundSaturatesForHugeValues() {
        assertThat(Advisor.niceRound(1e30)).isEqualTo(Long.MAX_VALUE);
        assertThat(Advisor.niceRound(Double.POSITIVE_INFINITY)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void flagsAnOverEstimatedAssumedSize() {
        assumed("Query.featured", 200, 3);

        Suggestion featured = suggestion("Query.featured");

        assertThat(featured.source()).isEqualTo(Source.ASSUMED_SIZE);
        assertThat(featured.samples()).isEqualTo(200);
        assertThat(featured.p50()).isEqualTo(3);
        assertThat(featured.p95()).isEqualTo(3);
        assertThat(featured.max()).isEqualTo(3);
        assertThat(featured.currentSize()).isEqualTo(50);
        assertThat(featured.suggestedSize()).isEqualTo(5); // niceRound(3 × 1.25 = 3.75)
        assertThat(featured.flags()).containsExactly(Flag.OVER_ESTIMATING);
        assertThat(featured.changesSize()).isTrue();
        assertThat(featured.slicing()).isNull();
    }

    @Test
    void flagsAnUnderEstimatedDefaultListSize() {
        assumed("Query.all", 200, 100); // bucket 64–127

        Suggestion all = suggestion("Query.all");

        assertThat(all.source()).isEqualTo(Source.DEFAULT_LIST_SIZE);
        assertThat(all.currentSize()).isEqualTo(50);
        assertThat(all.p95()).isEqualTo(127);
        assertThat(all.suggestedSize()).isEqualTo(200); // 127 × 1.25 = 158.75
        assertThat(all.flags()).containsExactly(Flag.UNDER_ESTIMATING);
    }

    @Test
    void aWellCalibratedSizeIsNotFlagged() {
        assumed("Query.featured", 200, 30); // p95 31 × 1.25 = 38.75 → 50

        Suggestion featured = suggestion("Query.featured");

        assertThat(featured.suggestedSize()).isEqualTo(50);
        assertThat(featured.flags()).isEmpty();
        assertThat(featured.changesSize()).isFalse();
    }

    @Test
    void overEstimatingMeansLessThanHalfTheCurrentSize() {
        assumed("Query.featured", 200, 15); // p95 15 × 1.25 = 18.75 → 20 < 50 / 2
        assertThat(suggestion("Query.featured").flags()).containsExactly(Flag.OVER_ESTIMATING);

        recorder.reset();
        assumed("Query.page", 200, 3); // p95 3 × 1.25 = 3.75 → 5, exactly 10 / 2: not less
        assertThat(suggestion("Query.page").suggestedSize()).isEqualTo(5);
        assertThat(suggestion("Query.page").flags()).isEmpty();
    }

    @Test
    void suggestsNothingBelowTheMinimumNumberOfSamples() {
        assumed("Query.featured", 199, 3);

        Suggestion featured = suggestion("Query.featured");

        assertThat(featured.samples()).isEqualTo(199);
        assertThat(featured.p95()).isEqualTo(3);
        assertThat(featured.suggestedSize()).isNull();
        assertThat(featured.flags()).isEmpty();
        assertThat(featured.changesSize()).isFalse();

        recorder.recordAssumed("Query.featured", 3);
        assertThat(suggestion("Query.featured").suggestedSize()).isEqualTo(5);
    }

    @Test
    void slicingFieldsOnlyGetTheReturnedRatio() {
        for (int i = 0; i < 300; i++) {
            recorder.recordSliced("Query.products", 10, 4);
        }

        Suggestion products = suggestion("Query.products");

        assertThat(products.source()).isEqualTo(Source.SLICING_ARGUMENTS);
        assertThat(products.samples()).isZero();
        assertThat(products.suggestedSize()).isNull();
        assertThat(products.flags()).isEmpty();
        assertThat(products.slicing()).isEqualTo(new Suggestion.Slicing(300, 3000, 1200));
        assertThat(products.slicing().returnedRatio()).isEqualTo(0.4);
        assertThat(new Suggestion.Slicing(0, 0, 0).returnedRatio()).isZero();
    }

    @Test
    void neverSuggestsAnAssumedSizeNextToRequiredSlicingArguments() {
        assumed("Query.strict", 300, 3); // slicing argument omitted: fell back to the default size

        Suggestion strict = suggestion("Query.strict");

        assertThat(strict.source()).isEqualTo(Source.SLICING_ARGUMENTS);
        assertThat(strict.samples()).isEqualTo(300);
        assertThat(strict.suggestedSize()).isNull();
    }

    @Test
    void optionalSlicingArgumentsMayGetAnAssumedSize() {
        assumed("Query.search", 200, 7);

        Suggestion search = suggestion("Query.search");

        assertThat(search.source()).isEqualTo(Source.DEFAULT_LIST_SIZE);
        assertThat(search.suggestedSize()).isEqualTo(10);
    }

    @Test
    void ignoresCoordinatesTheCurrentSchemaDoesNotHave() {
        assumed("Query.removed", 200, 3);
        assumed("Gone.field", 200, 3);
        assumed("nodot", 200, 3);

        assertThat(advisor.suggest(recorder, model, 50)).isEmpty();
    }

    @Test
    void rendersChangedSizesAsSdl() {
        assumed("Query.featured", 200, 3);
        assumed("Query.all", 200, 30); // 31 → 38.75 → 50 = default: no change, not printed
        assumed("Query.search", 200, 7);
        assumed("Query.page", 250, 1);

        String sdl = advisor.sdl(advisor.suggest(recorder, model, 50), model);

        assertThat(sdl).isEqualTo("""
                        # QLYRO advisor: suggested @listSize values (p95 x 1.25, rounded up; at least 200 observed lists per field)

                        # Query.featured: assumedSize 50 -> 5 (p95 3, max 3, 200 samples, OVER_ESTIMATING)
                        featured: [Product!]! @listSize(assumedSize: 5)

                        # Query.page: assumedSize 10 -> 2 (p95 1, max 1, 250 samples, OVER_ESTIMATING)
                        page(size: Int = 10, tag: String = "new"): [Product!]! @listSize(assumedSize: 2)

                        # Query.search: default list size 50 -> 10 (p95 7, max 7, 200 samples, OVER_ESTIMATING)
                        search(first: Int, last: Int): [Product!]! @listSize(assumedSize: 10, slicingArguments: ["first", "last"], requireOneSlicingArgument: false)
                        """);
    }

    @Test
    void sdlSaysWhenThereIsNothingToChange() {
        assertThat(advisor.sdl(List.of(), model)).endsWith("# No changes to suggest.\n");

        assumed("Query.featured", 10, 3);
        assertThat(advisor.sdl(advisor.suggest(recorder, model, 50), model))
                .endsWith("# No changes to suggest yet: 1 field(s) still below 200 samples.\n");
    }

    @Test
    void validatesItsSettings() {
        assertThat(advisor.minSamples()).isEqualTo(200);
        assertThat(advisor.headroom()).isEqualTo(1.25);
        assertThatIllegalArgumentException().isThrownBy(() -> new Advisor(0, 1.25));
        assertThatIllegalArgumentException().isThrownBy(() -> new Advisor(200, 0.9));
        assertThatIllegalArgumentException().isThrownBy(() -> new Advisor(200, Double.NaN));
        assertThatIllegalArgumentException().isThrownBy(() -> new Advisor(200, Double.POSITIVE_INFINITY));
        assertThat(new Advisor(1, 2).sdl(List.of(), model))
                .startsWith("# QLYRO advisor: suggested @listSize values (p95 x 2,");
        assertThat(new Advisor(1, 1.5).sdl(List.of(), model)).contains("p95 x 1.5,");
    }
}
