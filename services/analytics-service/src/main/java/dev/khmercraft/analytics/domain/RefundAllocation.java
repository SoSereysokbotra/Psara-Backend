package dev.khmercraft.analytics.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Spreads an order's refunded amount over its lines in proportion to each line's gross, rounded HALF_UP to cents
 * (A-9); the last line with a gross takes the rounding remainder, so the parts always add up. The refund is capped at
 * the lines' total: a refund of the delivery fee is not a product refund (Q-118).
 */
public final class RefundAllocation {

    private RefundAllocation() {
    }

    public static List<BigDecimal> allocate(BigDecimal refunded, List<BigDecimal> gross) {
        Objects.requireNonNull(gross, "gross");
        List<BigDecimal> parts = new ArrayList<>(gross.size());
        BigDecimal total = gross.stream().map(RefundAllocation::cents).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal toSpread = refunded == null ? BigDecimal.ZERO : cents(refunded).max(BigDecimal.ZERO).min(total);
        if (toSpread.signum() == 0) {
            gross.forEach(line -> parts.add(zero()));
            return parts;
        }
        int last = lastWithGross(gross);
        BigDecimal given = BigDecimal.ZERO;
        for (int i = 0; i < gross.size(); i++) {
            BigDecimal line = cents(gross.get(i));
            BigDecimal part;
            if (i == last) {
                part = toSpread.subtract(given);
            } else {
                part = toSpread.multiply(line).divide(total, 2, RoundingMode.HALF_UP);
            }
            given = given.add(part);
            parts.add(part);
        }
        return parts;
    }

    // Called only when the lines have a positive total, so one line has a gross.
    private static int lastWithGross(List<BigDecimal> gross) {
        int last = gross.size() - 1;
        while (cents(gross.get(last)).signum() <= 0) {
            last--;
        }
        return last;
    }

    private static BigDecimal cents(BigDecimal amount) {
        return amount == null ? zero() : amount.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }
}
