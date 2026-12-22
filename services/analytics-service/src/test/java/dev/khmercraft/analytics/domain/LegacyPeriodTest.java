package dev.khmercraft.analytics.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class LegacyPeriodTest {

    private static final Instant NOW = Instant.parse("2026-12-25T03:00:00Z");

    @Test
    void knownPeriods() {
        assertThat(LegacyPeriod.since("today", NOW)).isEqualTo(Instant.parse("2026-12-24T17:00:00Z"));
        assertThat(LegacyPeriod.since("7d", NOW)).isEqualTo(Instant.parse("2026-12-18T03:00:00Z"));
        assertThat(LegacyPeriod.since("30d", NOW)).isEqualTo(Instant.parse("2026-11-25T03:00:00Z"));
        assertThat(LegacyPeriod.since("all", NOW)).isEqualTo(Instant.EPOCH);
    }

    @Test
    void thirtyDaysByDefaultAndAllTimeForAnythingElse() {
        assertThat(LegacyPeriod.normalise(null)).isEqualTo("30d");
        assertThat(LegacyPeriod.normalise("")).isEqualTo("30d");
        assertThat(LegacyPeriod.since(null, NOW)).isEqualTo(Instant.parse("2026-11-25T03:00:00Z"));
        assertThat(LegacyPeriod.normalise("90d")).isEqualTo("90d");
        assertThat(LegacyPeriod.since("90d", NOW)).isEqualTo(Instant.EPOCH);
    }
}
