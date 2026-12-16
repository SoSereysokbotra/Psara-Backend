package dev.khmercraft.store.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** BR-31 and PLAN-1, PLAN-2: a paid plan counts until its expiry date, and never without one. */
class EffectivePlanTest {

    private static final Instant NOW = Instant.parse("2026-12-16T08:00:00Z");

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
        "STARTER,  null,                     STARTER",
        "STARTER,  2099-01-01T00:00:00Z,     STARTER",
        "STANDARD, null,                     STARTER",
        "STANDARD, 2026-12-16T08:00:00.001Z, STANDARD",
        "STANDARD, 2026-12-16T08:00:00Z,     STARTER",
        "PREMIUM,  2026-12-16T07:59:59Z,     STARTER",
        "PREMIUM,  2099-01-01T00:00:00Z,     PREMIUM",
    })
    void thePlanFollowsTheExpiryDate(SubscriptionPlan bought, Instant expiresAt, SubscriptionPlan expected) {
        assertThat(EffectivePlan.of(bought, expiresAt, NOW)).isEqualTo(expected);
    }
}
