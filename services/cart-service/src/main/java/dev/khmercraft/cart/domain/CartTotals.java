package dev.khmercraft.cart.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/** BR-01, BR-03 and BR-04: server-calculated money, rounded HALF_UP to cents. */
public record CartTotals(BigDecimal subtotal, BigDecimal deliveryFee, BigDecimal total) {

    public static CartTotals calculate(List<BigDecimal> lineSubtotals, boolean hasUnknownLine) {
        if (hasUnknownLine) {
            return new CartTotals(null, null, null);
        }
        BigDecimal subtotal = lineSubtotals.stream()
                .map(Objects::requireNonNull)
                .map(amount -> amount.setScale(2, RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal deliveryFee = DeliveryFee.forSubtotal(subtotal);
        BigDecimal total = subtotal.add(deliveryFee).setScale(2, RoundingMode.HALF_UP);
        return new CartTotals(subtotal, deliveryFee, total);
    }
}
