package dev.khmercraft.promotion.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * Dates of promotion requests. A full timestamp is taken as given; a date or a time without an
 * offset is read in {@code Asia/Phnom_Penh}, the marketplace's day (A-12, Q-94).
 */
final class PromotionTime {

    static final ZoneId MARKET = ZoneId.of("Asia/Phnom_Penh");

    private PromotionTime() {
    }

    /** Null for a blank value; a value that is not a date is a problem on {@code field}. */
    static Instant parse(Problems problems, String field, String value) {
        String trimmed = Problems.trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException notOffset) {
            try {
                return LocalDateTime.parse(trimmed).atZone(MARKET).toInstant();
            } catch (DateTimeParseException notLocal) {
                try {
                    return LocalDate.parse(trimmed).atStartOfDay(MARKET).toInstant();
                } catch (DateTimeParseException notDate) {
                    problems.add(field, "must be an ISO-8601 date");
                    return null;
                }
            }
        }
    }
}
