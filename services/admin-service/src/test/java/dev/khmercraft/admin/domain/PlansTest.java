package dev.khmercraft.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlansTest {

    private static final Instant NOW = Instant.parse("2026-11-15T00:00:00Z");
    private static final Map<String, BigDecimal> PRICES =
            Map.of("STANDARD", new BigDecimal("12.00"), "PREMIUM", new BigDecimal("29.00"));

    @Test
    void aPaidPlanCountsOnlyUntilItExpires() {
        assertThat(Plans.effective("PREMIUM", NOW.plusSeconds(1), NOW)).isEqualTo("PREMIUM");
        assertThat(Plans.effective("PREMIUM", NOW, NOW)).isEqualTo("STARTER");
        assertThat(Plans.effective("STANDARD", null, NOW)).isEqualTo("STARTER");
        assertThat(Plans.effective("STARTER", NOW.plusSeconds(60), NOW)).isEqualTo("STARTER");
        assertThat(Plans.effective(null, NOW.plusSeconds(60), NOW)).isEqualTo("STARTER");
    }

    @Test
    void labelsPricesAndMonthlyRevenueFollowTheLegacyTables() {
        assertThat(Plans.label("STANDARD")).isEqualTo("Growth");
        assertThat(Plans.label("PREMIUM")).isEqualTo("Professional");
        assertThat(Plans.label("STARTER")).isEqualTo("Starter");
        assertThat(Plans.LABELS.keySet()).containsExactly("STANDARD", "PREMIUM");
        assertThat(Plans.monthlyPrice("STARTER", PRICES)).isEqualByComparingTo("0.00");
        assertThat(Plans.monthlyPrice("PREMIUM", PRICES)).isEqualByComparingTo("29.00");
        assertThat(Plans.monthlyPrice("PREMIUM", Map.of())).as("no price known").isEqualByComparingTo("0.00");
        assertThat(Plans.mrr(3, 1, PRICES)).isEqualByComparingTo("65.00");
        assertThat(Plans.money(new BigDecimal("1.005"))).isEqualByComparingTo("1.01");
        assertThat(Plans.money(null)).isEqualByComparingTo("0.00");
    }
}
