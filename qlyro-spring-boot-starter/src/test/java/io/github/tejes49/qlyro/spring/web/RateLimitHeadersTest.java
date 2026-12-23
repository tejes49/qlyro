package io.github.tejes49.qlyro.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tejes49.qlyro.core.budget.BudgetSnapshot;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Field syntax of draft-ietf-httpapi-ratelimit-headers-12: each field is a structured-field List whose
 * member is the policy identifier (a String here) with Integer parameters ({@code q}, {@code w} for the
 * policy; {@code a}, {@code w}, {@code c} for the current limit).
 */
class RateLimitHeadersTest {

    /** One List member: sf-string followed by ";key=non-negative integer" parameters. */
    private static final Pattern MEMBER = Pattern.compile("\"qlyro\"(;[a-z]+=\\d{1,15})+");

    @Test
    void policyGivesTheQuotaAndTheSecondsToRefillAnEmptyBucket() {
        assertThat(RateLimitHeaders.policy(new BudgetSnapshot(1000, 958, 50))).isEqualTo("\"qlyro\";q=1000;w=20");
        assertThat(RateLimitHeaders.policy(new BudgetSnapshot(1000, 0, 300))).isEqualTo("\"qlyro\";q=1000;w=4");
        assertThat(RateLimitHeaders.policy(new BudgetSnapshot(10, 10, 1000))).isEqualTo("\"qlyro\";q=10;w=1");
    }

    @Test
    void rateLimitGivesAvailablePointsSecondsUntilFullAndTheRequestCost() {
        assertThat(RateLimitHeaders.rateLimit(new BudgetSnapshot(1000, 958, 50), 42))
                .isEqualTo("\"qlyro\";a=958;w=1;c=42");
        assertThat(RateLimitHeaders.rateLimit(new BudgetSnapshot(1000, 100, 50), 0))
                .isEqualTo("\"qlyro\";a=100;w=18");
        assertThat(RateLimitHeaders.rateLimit(new BudgetSnapshot(1000, 1000, 50), 0))
                .isEqualTo("\"qlyro\";a=1000;w=0");
    }

    @Test
    void omitsTheWindowWhenTheBucketNeverRefills() {
        assertThat(RateLimitHeaders.policy(new BudgetSnapshot(1000, 5, 0))).isEqualTo("\"qlyro\";q=1000");
        assertThat(RateLimitHeaders.rateLimit(new BudgetSnapshot(1000, 5, 0), 3))
                .isEqualTo("\"qlyro\";a=5;c=3");
    }

    @Test
    void everyValueIsOneStructuredFieldListMember() {
        BudgetSnapshot[] snapshots = {
            new BudgetSnapshot(1000, 958, 50), new BudgetSnapshot(1, 0, 1), new BudgetSnapshot(1000, 5, 0)
        };
        for (BudgetSnapshot snapshot : snapshots) {
            assertThat(RateLimitHeaders.policy(snapshot)).matches(MEMBER).contains(";q=");
            assertThat(RateLimitHeaders.rateLimit(snapshot, 7)).matches(MEMBER).contains(";a=");
        }
    }
}
