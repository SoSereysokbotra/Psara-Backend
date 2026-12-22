package dev.khmercraft.support.domain;

import java.time.Clock;
import java.time.ZoneId;

/**
 * Case numbers keep the legacy format {@code CASE-YYYY-NNNN} (STORE-13): the year of the day the case is opened
 * in Phnom Penh, and a number from a database sequence padded to four digits (a fifth digit is simply added,
 * as the legacy {@code padStart} did). The number does not restart each year, as the legacy count did not.
 */
public final class CaseNumbers {

    public static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Phnom_Penh");

    private final Clock clock;

    public CaseNumbers(Clock clock) {
        this.clock = clock;
    }

    public String format(long sequence) {
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        int year = clock.instant().atZone(MARKET_ZONE).getYear();
        return "CASE-%d-%04d".formatted(year, sequence);
    }

    /** The number part of a legacy case number, or -1 when it does not have the legacy format. */
    public static long sequenceOf(String caseNumber) {
        if (caseNumber == null || !caseNumber.matches("CASE-\\d{4}-\\d{1,12}")) {
            return -1;
        }
        return Long.parseLong(caseNumber.substring(caseNumber.lastIndexOf('-') + 1));
    }
}
