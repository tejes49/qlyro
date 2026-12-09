package io.github.tejes49.qlyro.core.calc;

import static io.github.tejes49.qlyro.core.calc.Fixtures.FEDERATION;
import static io.github.tejes49.qlyro.core.calc.Fixtures.IBM;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.tejes49.qlyro.core.calc.Fixtures.Priced;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** §6.6 argument cost, both models. Field weight is 0 (scalar return) so the total is a(f). */
class ArgumentCostTest {

    private static final String SDL = """
            enum Sort @cost(weight: 1) { NEW }
            input Range { from: Int @cost(weight: 2)  to: Int = 10 }
            input Filter { ranges: [Range]  tags: [String]  sort: Sort }
            type Query {
              f(ids: [ID] @cost(weight: 3)): Int
              g(ranges: [Range]): Int
              h(filter: Filter, sorts: [Sort]): Int
              m(matrix: [[Int]] @cost(weight: 1)): Int
            }
            """;

    private final Priced federation = Priced.of(SDL, FEDERATION);
    private final Priced ibm = federation.with(IBM);

    @Test
    void weightedScalarListChargesTheListOnceAndEveryItemAtTheSameWeightInFederation() {
        assertThat(federation.estimate("{ f(ids: [1, 2]) }").total()).isEqualTo(3 + 2 * 3);
    }

    @Test
    void weightedScalarListChargesItemsAtTheirOwnDefaultWeightInIbm() {
        assertThat(ibm.estimate("{ f(ids: [1, 2]) }").total()).isEqualTo(3);
    }

    @Test
    void inputObjectListItemsCostOnePlusTheirSuppliedFields() {
        // list weight 1 (input object default) + per item: 1 + from 2 (to's default is not supplied)
        String operation = "{ g(ranges: [{ from: 1 }, { to: 5 }]) }";

        assertThat(federation.estimate(operation).total()).isEqualTo(1 + (1 + 2) + 1);
        assertThat(ibm.estimate(operation).total()).isEqualTo(1 + (1 + 2) + 1);
    }

    @Test
    void nestedInputObjectsAndEnumsAddUp() {
        // filter 1 + ranges (1 + item 1 + from 2) + tags (0 + 0 + 0) + sort 1; sorts: list 1 + items
        String operation =
                "{ h(filter: { ranges: [{ from: 1 }], tags: [\"a\", \"b\"], sort: NEW }, sorts: [NEW, NEW]) }";

        assertThat(federation.estimate(operation).total()).isEqualTo(1 + (1 + 1 + 2) + 0 + 1 + (1 + 2 * 1));
        assertThat(ibm.estimate(operation).total()).isEqualTo(1 + (1 + 1 + 2) + 0 + 1 + (1 + 2 * 1));
    }

    @Test
    void variablesAreCostedLikeLiterals() {
        String operation = "query ($r: [Range]) { g(ranges: $r) }";
        Map<String, Object> variables = Map.of("r", List.of(Map.of("from", 1), Map.of()));

        assertThat(federation.estimate(operation, variables).total()).isEqualTo(1 + (1 + 2) + 1);
    }

    @Test
    void nestedListsChargeEachLevel() {
        // federation: 1 + [1 + 1 + 1] + [1 + 1] (every level and item at weight 1)
        assertThat(federation.estimate("{ m(matrix: [[1, 2], [3]]) }").total()).isEqualTo(1 + 3 + 2);
        // IBM: outer 1 + inner lists at Int default 0 + items 0
        assertThat(ibm.estimate("{ m(matrix: [[1, 2], [3]]) }").total()).isEqualTo(1);
    }

    @Test
    void singleValueForAListTypeCountsAsOneItem() {
        assertThat(federation.estimate("{ f(ids: 7) }").total()).isEqualTo(3 + 3);
    }

    @Test
    void nullItemsAndFieldsCostNothing() {
        assertThat(federation.estimate("{ f(ids: [1, null]) }").total()).isEqualTo(3 + 3);
        assertThat(federation.estimate("{ h(filter: { sort: null }) }").total()).isEqualTo(1);
    }
}
