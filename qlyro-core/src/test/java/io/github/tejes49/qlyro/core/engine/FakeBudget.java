package io.github.tejes49.qlyro.core.engine;

import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** One bucket for every key, frozen in time, recording each call as {@code "consume abc 162"}. */
final class FakeBudget implements CostBudget {

    final long capacity;
    final long restoreRate;
    long remaining;
    /** When set, every operation is let through without taking points, like a store that is down. */
    boolean uncharged;

    final List<String> calls = new ArrayList<>();

    FakeBudget(long capacity, long restoreRate, long remaining) {
        this.capacity = capacity;
        this.restoreRate = restoreRate;
        this.remaining = remaining;
    }

    @Override
    public BudgetDecision tryConsume(String clientKey, long points) {
        calls.add("consume " + clientKey + " " + points);
        if (uncharged) {
            return BudgetDecision.uncharged(remaining);
        }
        if (points <= remaining) {
            remaining -= points;
            return BudgetDecision.consumed(remaining);
        }
        long missing = points - remaining;
        return BudgetDecision.rejected(remaining, Math.max(1, (missing + restoreRate - 1) / restoreRate));
    }

    @Override
    public void refund(String clientKey, long points) {
        calls.add("refund " + clientKey + " " + points);
        remaining = Math.min(capacity, remaining + points);
    }

    @Override
    public Optional<BudgetSnapshot> snapshot(String clientKey) {
        return Optional.of(new BudgetSnapshot(capacity, remaining, restoreRate));
    }
}
