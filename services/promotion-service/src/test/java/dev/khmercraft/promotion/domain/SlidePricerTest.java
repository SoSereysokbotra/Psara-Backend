package dev.khmercraft.promotion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** BR-46, table-driven (P10-T2). */
class SlidePricerTest {

    @ParameterizedTest(name = "free={0} days={1} freeDays={2} rate={3} -> billable {4}, total {5}")
    @CsvSource({
        // PROMO-1: 10 days, free, 7 free days, rate 3 -> 9.00
        "true, 10, 7, 3, 3, 9.00",
        // PROMO-2: 5 days inside the free allowance -> 0.00
        "true, 5, 7, 3, 0, 0.00",
        // PROMO-3: not free, 10 days -> 30.00
        "false, 10, 7, 3, 10, 30.00",
        "true, 7, 7, 3, 0, 0.00",
        "true, 8, 7, 3, 1, 3.00",
        "true, 1, 0, 3, 1, 3.00",
        "false, 3, 0, 0, 3, 0.00",
        "true, 30, 7, 2.555, 23, 58.77",
        "false, 3, 7, 0.335, 3, 1.01",
    })
    void prices(boolean free, int days, int freeDays, String rate, int billable, String total) {
        SlidePricer.Quote quote = SlidePricer.quote(free, days, freeDays, new BigDecimal(rate));

        assertThat(quote.days()).isEqualTo(days);
        assertThat(quote.freeDays()).isEqualTo(freeDays);
        assertThat(quote.billableDays()).isEqualTo(billable);
        assertThat(quote.totalPrice()).isEqualByComparingTo(total);
        assertThat(quote.totalPrice().scale()).isEqualTo(2);
        assertThat(quote.requiresPayment()).isEqualTo(new BigDecimal(total).signum() > 0);
    }

    @Test
    @DisplayName("PROMO-2: a slide inside its free days needs no payment, so it is 'paid' (BR-47)")
    void freeSlideNeedsNoPayment() {
        assertThat(SlidePricer.quote(true, 5, 7, SlidePricer.DEFAULT_DAILY_RATE).requiresPayment()).isFalse();
    }

    @Test
    void rejectsImpossibleInputs() {
        assertThatThrownBy(() -> SlidePricer.quote(true, 0, 7, BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlidePricer.quote(true, -3, 7, BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlidePricer.quote(true, 3, -1, BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlidePricer.quote(true, 3, 0, new BigDecimal("-1")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SlidePricer.quote(true, 3, 0, null)).isInstanceOf(NullPointerException.class);
    }
}
