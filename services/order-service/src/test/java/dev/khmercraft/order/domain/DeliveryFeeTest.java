package dev.khmercraft.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class DeliveryFeeTest {

    @Test
    void appliesStandardFeeBelowFiftyAndZeroAtZeroOrFiftyPlus() {
        assertThat(DeliveryFee.forSubtotal(new BigDecimal("0.00"))).isEqualByComparingTo("0.00");
        assertThat(DeliveryFee.forSubtotal(new BigDecimal("49.99"))).isEqualByComparingTo("3.50");
        assertThat(DeliveryFee.forSubtotal(new BigDecimal("50.00"))).isEqualByComparingTo("0.00");
        assertThat(DeliveryFee.forSubtotal(new BigDecimal("120.00"))).isEqualByComparingTo("0.00");
    }
}
