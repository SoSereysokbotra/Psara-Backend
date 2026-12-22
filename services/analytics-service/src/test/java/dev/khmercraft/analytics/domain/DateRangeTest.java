package dev.khmercraft.analytics.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class DateRangeTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-25");

    @Test
    void defaultsToTheLastThirtyDays() {
        assertThat(DateRange.parse(null, " ", TODAY)).isEqualTo(new DateRange(LocalDate.parse("2026-11-26"), TODAY));
        assertThat(DateRange.parse(null, "2026-01-31", TODAY).from()).isEqualTo(LocalDate.parse("2026-01-02"));
        assertThat(DateRange.parse("2026-12-01", null, TODAY).to()).isEqualTo(TODAY);
    }

    @Test
    void allowsUpTo366Days() {
        assertThat(DateRange.parse("2024-01-01", "2024-12-31", TODAY).to()).isEqualTo(LocalDate.parse("2024-12-31"));
        assertThatThrownBy(() -> DateRange.parse("2025-01-01", "2026-01-02", TODAY))
                .isInstanceOfSatisfying(InvalidRangeException.class, e -> assertThat(e.field()).isEqualTo("to"));
        assertThat(DateRange.parse("2026-12-25", "2026-12-25", TODAY).from()).isEqualTo(TODAY);
    }

    @Test
    void refusesAReversedOrMalformedRange() {
        assertThatThrownBy(() -> DateRange.parse("2026-12-25", "2026-12-24", TODAY))
                .isInstanceOfSatisfying(InvalidRangeException.class, e -> assertThat(e.field()).isEqualTo("from"));
        assertThatThrownBy(() -> DateRange.parse("25/12/2026", null, TODAY))
                .isInstanceOfSatisfying(InvalidRangeException.class, e -> assertThat(e.field()).isEqualTo("from"));
        assertThatThrownBy(() -> DateRange.parse(null, "soon", TODAY))
                .isInstanceOfSatisfying(InvalidRangeException.class, e -> assertThat(e.field()).isEqualTo("to"));
    }

    @Test
    void daysArePhnomPenhDays() {
        DateRange christmas = new DateRange(TODAY, TODAY);
        assertThat(christmas.start()).isEqualTo(Instant.parse("2026-12-24T17:00:00Z"));
        assertThat(christmas.end()).isEqualTo(Instant.parse("2026-12-25T17:00:00Z"));
        assertThat(DateRange.day(Instant.parse("2026-12-24T17:30:00Z"))).isEqualTo(TODAY);
    }
}
