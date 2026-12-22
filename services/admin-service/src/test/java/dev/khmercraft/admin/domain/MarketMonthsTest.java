package dev.khmercraft.admin.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class MarketMonthsTest {

    @Test
    void theMonthTurnsAtMidnightInPhnomPenh() {
        MarketMonths lateOctoberUtc = MarketMonths.at(Instant.parse("2026-10-31T17:30:00Z"));

        assertThat(lateOctoberUtc.current().toString()).isEqualTo("2026-11");
        assertThat(lateOctoberUtc.monthStart()).isEqualTo(Instant.parse("2026-10-31T17:00:00Z"));
        assertThat(lateOctoberUtc.seriesStart()).isEqualTo(Instant.parse("2026-05-31T17:00:00Z"));
    }

    @Test
    void theSeriesIsSixMonthsOldestFirstAcrossAYear() {
        MarketMonths february = MarketMonths.at(Instant.parse("2027-02-10T00:00:00Z"));

        assertThat(february.series()).extracting(MarketMonths::key)
                .containsExactly("2026-09", "2026-10", "2026-11", "2026-12", "2027-01", "2027-02");
        assertThat(february.series()).extracting(MarketMonths::label)
                .containsExactly("Sep", "Oct", "Nov", "Dec", "Jan", "Feb");
    }
}
