package dev.khmercraft.analytics.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * An inclusive range of market days (Asia/Phnom_Penh, A-12). Feature 55: the last 30 days by default, at most 366
 * days; {@code from} after {@code to} is refused (ANA-6).
 */
public record DateRange(LocalDate from, LocalDate to) {

    public static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Phnom_Penh");
    public static final int DEFAULT_DAYS = 30;
    public static final int MAX_DAYS = 366;

    public static DateRange parse(String from, String to, LocalDate today) {
        LocalDate end = blank(to) ? today : date("to", to);
        LocalDate start = blank(from) ? end.minusDays(DEFAULT_DAYS - 1L) : date("from", from);
        if (start.isAfter(end)) {
            throw new InvalidRangeException("from", "must not be after to");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
            throw new InvalidRangeException("to", "the range is at most " + MAX_DAYS + " days");
        }
        return new DateRange(start, end);
    }

    /** The first instant of {@code from}. */
    public Instant start() {
        return from.atStartOfDay(MARKET_ZONE).toInstant();
    }

    /** The first instant after {@code to}. */
    public Instant end() {
        return to.plusDays(1).atStartOfDay(MARKET_ZONE).toInstant();
    }

    public static LocalDate day(Instant instant) {
        return instant.atZone(MARKET_ZONE).toLocalDate();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static LocalDate date(String field, String value) {
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException malformed) {
            throw new InvalidRangeException(field, "must be a date (YYYY-MM-DD)");
        }
    }
}
