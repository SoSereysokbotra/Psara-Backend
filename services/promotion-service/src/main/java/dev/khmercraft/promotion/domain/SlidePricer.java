package dev.khmercraft.promotion.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * BR-46 slide pricing, the one place it is computed: {@code billableDays = isFree ? max(0, days − freeDays) : days};
 * {@code totalPrice = round(billableDays × dailyRate)} to cents, {@code HALF_UP} (A-9).
 */
public final class SlidePricer {

    public static final int DEFAULT_DAYS = 7;
    public static final int DEFAULT_FREE_DAYS = 7;
    public static final BigDecimal DEFAULT_DAILY_RATE = new BigDecimal("3");

    private SlidePricer() {
    }

    /**
     * The price of a slide. {@code requiresPayment} is the inverse of the legacy {@code isPaid}: a
     * slide that costs nothing is "paid" from the start (BR-47).
     */
    public record Quote(int days, int freeDays, int billableDays, BigDecimal dailyRate, BigDecimal totalPrice) {

        public boolean requiresPayment() {
            return totalPrice.signum() > 0;
        }
    }

    public static Quote quote(boolean isFree, int days, int freeDays, BigDecimal dailyRate) {
        if (days < 1) {
            throw new IllegalArgumentException("days must be at least 1");
        }
        if (freeDays < 0) {
            throw new IllegalArgumentException("freeDays must not be negative");
        }
        BigDecimal rate = Objects.requireNonNull(dailyRate, "dailyRate");
        if (rate.signum() < 0) {
            throw new IllegalArgumentException("dailyRate must not be negative");
        }
        int billableDays = isFree ? Math.max(0, days - freeDays) : days;
        BigDecimal total = rate.multiply(BigDecimal.valueOf(billableDays)).setScale(2, RoundingMode.HALF_UP);
        return new Quote(days, freeDays, billableDays, rate.setScale(2, RoundingMode.HALF_UP), total);
    }
}
