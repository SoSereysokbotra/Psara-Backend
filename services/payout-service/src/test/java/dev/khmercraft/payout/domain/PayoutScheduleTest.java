package dev.khmercraft.payout.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayoutScheduleTest {

    private static final int FRIDAY = 5;
    private static final int SUNDAY = 0;

    @Test
    @DisplayName("WEEKLY: the chosen weekday today or later this week")
    void weekly() {
        LocalDate wednesday = LocalDate.of(2026, 12, 23);
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, FRIDAY, wednesday)).isEqualTo("2026-12-25");
        LocalDate friday = LocalDate.of(2026, 12, 25);
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, FRIDAY, friday)).isEqualTo(friday);
        LocalDate saturday = LocalDate.of(2026, 12, 26);
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, FRIDAY, saturday)).isEqualTo("2027-01-01");
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, SUNDAY, saturday)).isEqualTo("2026-12-27");
    }

    @Test
    @DisplayName("BIWEEKLY: only weeks with an even index from the Unix epoch, so the cycle never drifts")
    void biweeklyParity() {
        LocalDate first = PayoutSchedule.nextPayoutDate(ScheduleType.BIWEEKLY, FRIDAY, LocalDate.of(2026, 12, 21));
        assertThat(first.getDayOfWeek()).isEqualTo(DayOfWeek.FRIDAY);
        assertThat(Math.floorMod(Math.floorDiv(first.toEpochDay(), 7), 2)).isZero();
        LocalDate weekAfter = PayoutSchedule.nextPayoutDate(ScheduleType.BIWEEKLY, FRIDAY, first.plusDays(1));
        assertThat(weekAfter).isEqualTo(first.plusWeeks(2));
        // The odd week in between is skipped.
        LocalDate oddWeekMonday = first.plusDays(3);
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.BIWEEKLY, FRIDAY, oddWeekMonday)).isEqualTo(first.plusWeeks(2));
        assertThat(PayoutSchedule.isPayoutDay(ScheduleType.BIWEEKLY, FRIDAY, first)).isTrue();
        assertThat(PayoutSchedule.isPayoutDay(ScheduleType.BIWEEKLY, FRIDAY, first.plusWeeks(1))).isFalse();
    }

    @Test
    @DisplayName("MONTHLY: the first chosen weekday of the month, or of next month once it has passed")
    void monthlyFirstWeekday() {
        // December 2026: the first Friday is the 4th.
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.MONTHLY, FRIDAY, LocalDate.of(2026, 12, 1)))
                .isEqualTo("2026-12-04");
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.MONTHLY, FRIDAY, LocalDate.of(2026, 12, 4)))
                .isEqualTo("2026-12-04");
        // Passed: January 2027's first Friday is the 1st.
        assertThat(PayoutSchedule.nextPayoutDate(ScheduleType.MONTHLY, FRIDAY, LocalDate.of(2026, 12, 5)))
                .isEqualTo("2027-01-01");
        assertThat(PayoutSchedule.isPayoutDay(ScheduleType.MONTHLY, FRIDAY, LocalDate.of(2026, 12, 11))).isFalse();
    }

    @Test
    void weeklyPayoutDay() {
        assertThat(PayoutSchedule.isPayoutDay(ScheduleType.WEEKLY, FRIDAY, LocalDate.of(2026, 12, 25))).isTrue();
        assertThat(PayoutSchedule.isPayoutDay(ScheduleType.WEEKLY, FRIDAY, LocalDate.of(2026, 12, 24))).isFalse();
    }

    @Test
    void rejectsInvalidInput() {
        LocalDate today = LocalDate.of(2026, 12, 22);
        assertThatThrownBy(() -> PayoutSchedule.nextPayoutDate(null, FRIDAY, today)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, FRIDAY, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, -1, today))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayoutSchedule.nextPayoutDate(ScheduleType.WEEKLY, 7, today))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
