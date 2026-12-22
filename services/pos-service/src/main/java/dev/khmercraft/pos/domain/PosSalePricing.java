package dev.khmercraft.pos.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Money of a POS sale and of a refund (§20.10, BR-01: {@code HALF_UP} to cents at every step). Prices
 * come from catalog, never from the request (A-10); discount and tax are the cashier's.
 */
public final class PosSalePricing {

    private static final int SCALE = 2;

    private PosSalePricing() {
    }

    /** One line as priced by catalog. */
    public record PricedLine(BigDecimal unitPrice, int quantity) {

        public BigDecimal lineTotal() {
            return money(unitPrice.multiply(BigDecimal.valueOf(quantity)));
        }
    }

    /** {@code total = max(0, subtotal − discount + tax)}, as the legacy POS computed it. */
    public record Totals(BigDecimal subtotal, BigDecimal discount, BigDecimal tax, BigDecimal total) {
    }

    /** A missing or negative discount or tax counts as zero (legacy {@code Math.max(0, …)}). */
    public static Totals totals(List<PricedLine> lines, BigDecimal discount, BigDecimal tax) {
        BigDecimal subtotal = BigDecimal.ZERO.setScale(SCALE);
        for (PricedLine line : lines) {
            subtotal = subtotal.add(line.lineTotal());
        }
        BigDecimal discountAmount = nonNegative(discount);
        BigDecimal taxAmount = nonNegative(tax);
        BigDecimal total = subtotal.subtract(discountAmount).add(taxAmount).max(BigDecimal.ZERO);
        return new Totals(subtotal, discountAmount, taxAmount, money(total));
    }

    /** Cash handed over; a missing amount means the exact total (legacy). */
    public static BigDecimal received(BigDecimal cashReceived, BigDecimal total) {
        return cashReceived == null ? money(total) : money(cashReceived);
    }

    /** Change due for an over-tender. Callers refuse an under-tender first. */
    public static BigDecimal change(BigDecimal received, BigDecimal total) {
        return money(received.subtract(total).max(BigDecimal.ZERO));
    }

    /**
     * What a refund of some sold goods pays back: their share of what the customer paid, so a discount or
     * tax on the sale is shared out in proportion (Q-104). Returning everything pays back the whole total.
     */
    public static BigDecimal refundAmount(
            BigDecimal returnedGross, BigDecimal saleSubtotal, BigDecimal saleTotal, boolean everythingReturned) {
        if (everythingReturned) {
            return money(saleTotal);
        }
        if (saleSubtotal.signum() == 0) {
            return BigDecimal.ZERO.setScale(SCALE);
        }
        BigDecimal share = returnedGross.multiply(saleTotal).divide(saleSubtotal, SCALE, RoundingMode.HALF_UP);
        return share.min(money(saleTotal));
    }

    /**
     * Shares {@code amount} over lines in proportion to their gross value, in cents; the last line takes the
     * rounding remainder, so the shares always add up to {@code amount}.
     */
    public static List<BigDecimal> allocate(List<BigDecimal> grosses, BigDecimal amount) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal gross : grosses) {
            total = total.add(gross);
        }
        List<BigDecimal> shares = new ArrayList<>(grosses.size());
        BigDecimal given = BigDecimal.ZERO.setScale(SCALE);
        for (int i = 0; i < grosses.size(); i++) {
            BigDecimal share;
            if (i == grosses.size() - 1) {
                share = money(amount).subtract(given);
            } else if (total.signum() == 0) {
                share = BigDecimal.ZERO.setScale(SCALE);
            } else {
                share = grosses.get(i).multiply(amount).divide(total, SCALE, RoundingMode.HALF_UP);
            }
            shares.add(share);
            given = given.add(share);
        }
        return shares;
    }

    private static BigDecimal nonNegative(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(SCALE) : money(value.max(BigDecimal.ZERO));
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
