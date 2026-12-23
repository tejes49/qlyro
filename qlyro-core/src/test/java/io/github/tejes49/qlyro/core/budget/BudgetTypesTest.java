package io.github.tejes49.qlyro.core.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class BudgetTypesTest {

    @Test
    void consumedDecisionHasNoRetryDelay() {
        assertThat(BudgetDecision.consumed(838)).isEqualTo(new BudgetDecision(true, 838, 0));
        assertThat(BudgetDecision.rejected(100, 2)).isEqualTo(new BudgetDecision(false, 100, 2));
    }

    @Test
    void decisionRejectsInconsistentValues() {
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetDecision(true, -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetDecision(true, 5, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> BudgetDecision.rejected(5, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetDecision(false, 5, 1, true));
    }

    @Test
    void onlyRealConsumptionIsCharged() {
        assertThat(BudgetDecision.consumed(838).charged()).isTrue();
        assertThat(new BudgetDecision(true, 838, 0).charged()).isTrue();
        assertThat(BudgetDecision.rejected(100, 2).charged()).isFalse();
        assertThat(BudgetDecision.uncharged(0)).isEqualTo(new BudgetDecision(true, 0, 0, false));
        assertThat(NoopBudget.INSTANCE.tryConsume("a", 162).charged()).isFalse();
    }

    @Test
    void snapshotAndPolicyRejectOutOfRangeValues() {
        assertThat(new BudgetSnapshot(1000, 958, 50).remaining()).isEqualTo(958);
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetSnapshot(-1, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetSnapshot(0, -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetSnapshot(0, 0, -1));

        assertThat(new BudgetPolicy(1000, 50).capacity()).isEqualTo(1000);
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetPolicy(0, 50));
        assertThatIllegalArgumentException().isThrownBy(() -> new BudgetPolicy(1000, 0));
    }

    @Test
    void noopBudgetAlwaysAllowsAndKeepsNoState() {
        assertThat(NoopBudget.INSTANCE.tryConsume("any", Long.MAX_VALUE).consumed())
                .isTrue();
        NoopBudget.INSTANCE.refund("any", 5);
        assertThat(NoopBudget.INSTANCE.snapshot("any")).isEmpty();
    }
}
