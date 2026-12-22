package dev.khmercraft.payout.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** Payout days are business days in Cambodia: the schedule is evaluated in Asia/Phnom_Penh (PHASE-P9 §7). */
final class PayoutTime {

    static final ZoneId ZONE = ZoneId.of("Asia/Phnom_Penh");

    private PayoutTime() {
    }

    static LocalDate today(Clock clock) {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }
}
