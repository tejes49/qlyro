package io.github.tejes49.qlyro.core.calc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class CostResultTest {

    @Test
    void pointsAreTheCeilingAndNeverNegative() {
        assertThat(CostResult.toPoints(162)).isEqualTo(162);
        assertThat(CostResult.toPoints(161.2)).isEqualTo(162);
        assertThat(CostResult.toPoints(0)).isZero();
        assertThat(CostResult.toPoints(-3)).isZero();
        assertThat(new CostResult(41.01, List.of(), null).points()).isEqualTo(42);
    }

    @Test
    void overflowIsTheLargestPossibleCost() {
        assertThat(CostResult.toPoints(Double.NaN)).isEqualTo(Long.MAX_VALUE);
        assertThat(CostResult.toPoints(Double.POSITIVE_INFINITY)).isEqualTo(Long.MAX_VALUE);
        assertThat(CostResult.toPoints(Double.NEGATIVE_INFINITY)).isEqualTo(Long.MAX_VALUE);
        assertThat(CostResult.toPoints(1e30)).isEqualTo(Long.MAX_VALUE);
        assertThat(CostResult.toPoints(0x1p62)).isEqualTo(1L << 62);
    }

    @Test
    void resultsAreImmutable() {
        java.util.ArrayList<SlicingViolation> violations = new java.util.ArrayList<>();
        CostResult result = new CostResult(1, violations, null);
        violations.add(new SlicingViolation("Query.a", List.of("first"), List.of()));

        assertThat(result.slicingViolations()).isEmpty();
    }
}
