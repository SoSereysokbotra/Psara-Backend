package dev.khmercraft.payout.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Settlement of one store's share of one order (BR-19…BR-22). Pure: every amount is rounded
 * {@code HALF_UP} to cents at the steps the legacy {@code payouts.service.ts} rounds (A-9).
 */
public final class CommissionCalculator {

    /** BR-21: online payments land in the platform's merchant account. */
    public static final Set<String> PLATFORM_COLLECTED = Set.of("ABA_PAYWAY", "ABA_DEMO", "STRIPE_SANDBOX");

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private CommissionCalculator() {
    }

    /** One settled line: {@code base = max(0, gross − refunded)}, signed {@code net}. */
    public record Settlement(BigDecimal gross, BigDecimal refunded, BigDecimal commission, BigDecimal net) {
    }

    /** BR-21: who collected the money; empty for methods outside marketplace settlement (POS). */
    public static Optional<CollectedBy> collectedBy(String paymentMethod) {
        if (paymentMethod == null) {
            return Optional.empty();
        }
        if (PLATFORM_COLLECTED.contains(paymentMethod)) {
            return Optional.of(CollectedBy.KHMERCRAFT);
        }
        return "COD".equals(paymentMethod) ? Optional.of(CollectedBy.SELLER) : Optional.empty();
    }

    /** BR-22: only delivered, paid, non-POS, non-voided, not fully refunded orders count. */
    public static boolean eligible(
            String orderStatus, String paymentStatus, String channel, boolean voided, String refundStatus) {
        return "DELIVERED".equals(orderStatus)
                && "PAID".equals(paymentStatus)
                && !"POS".equals(channel)
                && !voided
                && !"FULL".equals(refundStatus);
    }

    /** BR-20: the store's share of the order refund, {@code round(refunded × storeGross / subtotal)}. */
    public static BigDecimal proratedRefund(BigDecimal orderRefunded, BigDecimal storeGross, BigDecimal orderSubtotal) {
        if (orderRefunded == null || orderSubtotal == null || orderSubtotal.signum() <= 0) {
            return cents(BigDecimal.ZERO);
        }
        return orderRefunded.multiply(storeGross).divide(orderSubtotal, 2, RoundingMode.HALF_UP);
    }

    /** BR-19, BR-20, BR-21 for one store's gross and refunded share at {@code ratePercent}. */
    public static Settlement settle(BigDecimal gross, BigDecimal refunded, BigDecimal ratePercent, CollectedBy collectedBy) {
        Objects.requireNonNull(collectedBy, "collectedBy must not be null");
        BigDecimal grossCents = cents(gross);
        BigDecimal refundedCents = cents(refunded);
        BigDecimal base = grossCents.subtract(refundedCents).max(BigDecimal.ZERO);
        BigDecimal commission = base.multiply(ratePercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal net = collectedBy == CollectedBy.KHMERCRAFT ? cents(base.subtract(commission)) : commission.negate();
        return new Settlement(grossCents, refundedCents, commission, net);
    }

    private static BigDecimal cents(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
