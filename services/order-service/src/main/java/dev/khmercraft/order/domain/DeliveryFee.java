package dev.khmercraft.order.domain;

import java.math.BigDecimal;

/** BR-03: one flat delivery fee below the free-delivery threshold. */
public final class DeliveryFee {

    private static final BigDecimal FREE_DELIVERY_THRESHOLD = new BigDecimal("50.00");
    private static final BigDecimal STANDARD_FEE = new BigDecimal("3.50");

    private DeliveryFee() {
    }

    public static BigDecimal forSubtotal(BigDecimal subtotal) {
        if (subtotal.signum() == 0 || subtotal.compareTo(FREE_DELIVERY_THRESHOLD) >= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        return STANDARD_FEE;
    }
}
