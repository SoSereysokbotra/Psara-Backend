package dev.khmercraft.payout.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * BR-27: the next scheduled payout day, today included, as a calendar date in
 * {@code Asia/Phnom_Penh} (the caller converts "now" to that zone). {@code payoutWeekday} counts
 * from Sunday = 0, as the legacy settings do.
 */
public final class PayoutSchedule {

    private PayoutSchedule() {
    }

    public static LocalDate nextPayoutDate(ScheduleType schedule, int payoutWeekday, LocalDate today) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        Objects.requireNonNull(today, "today must not be null");
        if (payoutWeekday < 0 || payoutWeekday > 6) {
            throw new IllegalArgumentException("payoutWeekday must be 0..6");
        }
        if (schedule == ScheduleType.MONTHLY) {
            // First chosen weekday of this month if not yet passed, otherwise of next month.
            LocalDate thisMonth = firstWeekdayOfMonth(today.withDayOfMonth(1), payoutWeekday);
            return thisMonth.isBefore(today) ? firstWeekdayOfMonth(today.withDayOfMonth(1).plusMonths(1), payoutWeekday) : thisMonth;
        }
        LocalDate day = onOrAfter(today, payoutWeekday);
        if (schedule == ScheduleType.BIWEEKLY && Math.floorMod(Math.floorDiv(day.toEpochDay(), 7), 2) == 1) {
            // Even week indices from the Unix epoch only, so the cycle never drifts.
            day = day.plusWeeks(1);
        }
        return day;
    }

    /** Whether {@code today} is the payout day under the schedule (run-due honours this, P9-T10). */
    public static boolean isPayoutDay(ScheduleType schedule, int payoutWeekday, LocalDate today) {
        return nextPayoutDate(schedule, payoutWeekday, today).equals(today);
    }

    private static LocalDate firstWeekdayOfMonth(LocalDate firstOfMonth, int payoutWeekday) {
        return onOrAfter(firstOfMonth, payoutWeekday);
    }

    private static LocalDate onOrAfter(LocalDate from, int payoutWeekday) {
        int current = from.getDayOfWeek().getValue() % 7;
        return from.plus(Math.floorMod(payoutWeekday - current, 7), ChronoUnit.DAYS);
    }
}
