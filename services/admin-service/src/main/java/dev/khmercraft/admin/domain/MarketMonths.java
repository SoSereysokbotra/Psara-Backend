package dev.khmercraft.admin.domain;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/**
 * The months of the admin overview, in the market's zone (A-12): the current month and the five before it (legacy
 * {@code startOfMonth(now, 5)}). Keys are {@code YYYY-MM}, labels the short English month name.
 */
public record MarketMonths(YearMonth current) {

    public static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Phnom_Penh");
    public static final int SERIES_LENGTH = 6;

    public static MarketMonths at(Instant now) {
        return new MarketMonths(YearMonth.from(now.atZone(MARKET_ZONE)));
    }

    /** The start of the current month. */
    public Instant monthStart() {
        return start(current);
    }

    /** The start of the first month of the series. */
    public Instant seriesStart() {
        return start(current.minusMonths(SERIES_LENGTH - 1));
    }

    /** The six months, oldest first. */
    public List<YearMonth> series() {
        return IntStream.range(0, SERIES_LENGTH).mapToObj(i -> current.minusMonths(SERIES_LENGTH - 1 - i)).toList();
    }

    public static String key(YearMonth month) {
        return month.toString();
    }

    public static String label(YearMonth month) {
        return month.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
    }

    private static Instant start(YearMonth month) {
        return month.atDay(1).atStartOfDay(MARKET_ZONE).toInstant();
    }
}
