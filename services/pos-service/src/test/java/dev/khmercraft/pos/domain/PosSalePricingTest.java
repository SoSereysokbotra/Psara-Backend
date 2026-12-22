package dev.khmercraft.pos.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.pos.domain.PosSalePricing.PricedLine;
import dev.khmercraft.pos.domain.PosSalePricing.Totals;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PosSalePricingTest {

    private static final List<PricedLine> LINES = List.of(
            new PricedLine(new BigDecimal("12.50"), 2), new PricedLine(new BigDecimal("3.335"), 3));

    @Test
    void totalIsSubtotalLessDiscountPlusTaxRoundedHalfUp() {
        Totals totals = PosSalePricing.totals(LINES, new BigDecimal("5"), new BigDecimal("1.005"));

        assertThat(LINES.get(1).lineTotal()).isEqualTo(new BigDecimal("10.01"));
        assertThat(totals.subtotal()).isEqualTo(new BigDecimal("35.01"));
        assertThat(totals.discount()).isEqualTo(new BigDecimal("5.00"));
        assertThat(totals.tax()).isEqualTo(new BigDecimal("1.01"));
        assertThat(totals.total()).isEqualTo(new BigDecimal("31.02"));
    }

    @Test
    void missingOrNegativeDiscountAndTaxCountAsZeroAndTheTotalNeverGoesBelowZero() {
        assertThat(PosSalePricing.totals(LINES, null, null).total()).isEqualTo(new BigDecimal("35.01"));
        assertThat(PosSalePricing.totals(LINES, new BigDecimal("-3"), new BigDecimal("-1")).total())
                .isEqualTo(new BigDecimal("35.01"));
        assertThat(PosSalePricing.totals(LINES, new BigDecimal("50"), null).total()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void cashReceivedDefaultsToTheTotalAndChangeIsTheOverTender() {
        assertThat(PosSalePricing.received(null, new BigDecimal("31.02"))).isEqualTo(new BigDecimal("31.02"));
        assertThat(PosSalePricing.received(new BigDecimal("40"), new BigDecimal("31.02"))).isEqualTo(new BigDecimal("40.00"));
        assertThat(PosSalePricing.change(new BigDecimal("40.00"), new BigDecimal("31.02"))).isEqualTo(new BigDecimal("8.98"));
        assertThat(PosSalePricing.change(new BigDecimal("31.02"), new BigDecimal("31.02"))).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void aPartialRefundPaysBackItsShareOfWhatWasPaid() {
        // 25.00 of a 35.01 subtotal that was paid 31.02 after discount and tax.
        assertThat(PosSalePricing.refundAmount(new BigDecimal("25.00"), new BigDecimal("35.01"), new BigDecimal("31.02"), false))
                .isEqualTo(new BigDecimal("22.15"));
        assertThat(PosSalePricing.refundAmount(new BigDecimal("35.01"), new BigDecimal("35.01"), new BigDecimal("31.02"), true))
                .isEqualTo(new BigDecimal("31.02"));
        assertThat(PosSalePricing.refundAmount(new BigDecimal("5"), BigDecimal.ZERO, BigDecimal.ZERO, false))
                .isEqualTo(new BigDecimal("0.00"));
        assertThat(PosSalePricing.refundAmount(new BigDecimal("40"), new BigDecimal("35.01"), new BigDecimal("31.02"), false))
                .as("never more than was paid").isEqualTo(new BigDecimal("31.02"));
    }

    @Test
    void allocationAddsUpToTheAmountWithTheRemainderOnTheLastLine() {
        List<BigDecimal> shares = PosSalePricing.allocate(
                List.of(new BigDecimal("10"), new BigDecimal("10"), new BigDecimal("10")), new BigDecimal("10.00"));

        assertThat(shares).containsExactly(new BigDecimal("3.33"), new BigDecimal("3.33"), new BigDecimal("3.34"));
        assertThat(PosSalePricing.allocate(List.of(BigDecimal.ZERO, BigDecimal.ZERO), new BigDecimal("4")))
                .containsExactly(new BigDecimal("0.00"), new BigDecimal("4.00"));
        assertThat(PosSalePricing.allocate(List.of(), BigDecimal.ONE)).isEmpty();
    }
}
