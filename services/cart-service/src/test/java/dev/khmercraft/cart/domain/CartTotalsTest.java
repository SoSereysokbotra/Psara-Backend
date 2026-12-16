package dev.khmercraft.cart.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class CartTotalsTest {

    @Test
    void calculatesAndRoundsTheSubtotalAndTotal() {
        CartTotals totals = CartTotals.calculate(List.of(new BigDecimal("20.00"), new BigDecimal("20.00")), false);

        assertThat(totals.subtotal()).isEqualByComparingTo("40.00");
        assertThat(totals.deliveryFee()).isEqualByComparingTo("3.50");
        assertThat(totals.total()).isEqualByComparingTo("43.50");
    }

    @Test
    void unknownPriceMakesAllCartTotalsUnknown() {
        CartTotals totals = CartTotals.calculate(List.of(new BigDecimal("42.00")), true);

        assertThat(totals.subtotal()).isNull();
        assertThat(totals.deliveryFee()).isNull();
        assertThat(totals.total()).isNull();
    }
}
