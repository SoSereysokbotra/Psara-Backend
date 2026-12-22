package dev.khmercraft.analytics.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * The legacy {@code period} of {@code GET /api/sellers/my-stores/{id}/analytics}: {@code today}, {@code 7d},
 * {@code 30d} (the default) or {@code all}. As in the legacy API, any other value counts every order (Q-119);
 * "today" starts at midnight in Phnom Penh (A-12).
 */
public final class LegacyPeriod {

    public static final String DEFAULT = "30d";

    private LegacyPeriod() {
    }

    public static String normalise(String period) {
        return period == null || period.isBlank() ? DEFAULT : period;
    }

    public static Instant since(String period, Instant now) {
        return switch (normalise(period)) {
            case "today" -> DateRange.day(now).atStartOfDay(DateRange.MARKET_ZONE).toInstant();
            case "7d" -> now.minus(Duration.ofDays(7));
            case "30d" -> now.minus(Duration.ofDays(30));
            default -> Instant.EPOCH;
        };
    }
}
