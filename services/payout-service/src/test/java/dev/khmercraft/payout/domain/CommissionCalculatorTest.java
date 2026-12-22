package dev.khmercraft.payout.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CommissionCalculatorTest {

    private static final BigDecimal THREE = new BigDecimal("3");

    @Test
    @DisplayName("PAYOUT-1: 3% of $100 paid online is 3.00 commission and 97.00 owed to the seller")
    void onlineOrderNetIsPositive() {
        CommissionCalculator.Settlement settled =
                CommissionCalculator.settle(new BigDecimal("100"), BigDecimal.ZERO, THREE, CollectedBy.KHMERCRAFT);
        assertThat(settled.gross()).isEqualByComparingTo("100.00");
        assertThat(settled.refunded()).isEqualByComparingTo("0.00");
        assertThat(settled.commission()).isEqualByComparingTo("3.00");
        assertThat(settled.net()).isEqualByComparingTo("97.00");
    }

    @Test
    @DisplayName("PAYOUT-2: 3% of $100 cash on delivery is -3.00: the seller owes the commission (BR-21)")
    void codOrderNetIsNegativeCommission() {
        CommissionCalculator.Settlement settled =
                CommissionCalculator.settle(new BigDecimal("100"), BigDecimal.ZERO, THREE, CollectedBy.SELLER);
        assertThat(settled.commission()).isEqualByComparingTo("3.00");
        assertThat(settled.net()).isEqualByComparingTo("-3.00");
    }

    @ParameterizedTest(name = "{0} at {1}% -> commission {2}")
    @DisplayName("BR-19: commission rounds HALF_UP at the half-cent boundary")
    @CsvSource({
        "0.50, 1, 0.01",
        "0.49, 1, 0.00",
        "16.50, 3, 0.50",
        "16.49, 3, 0.49",
        "0.15, 3.33, 0.00",
        "1.65, 3.03, 0.05",
        "33.50, 1.5, 0.50",
    })
    void commissionRoundsHalfUp(String base, String rate, String expected) {
        CommissionCalculator.Settlement settled = CommissionCalculator.settle(
                new BigDecimal(base), BigDecimal.ZERO, new BigDecimal(rate), CollectedBy.KHMERCRAFT);
        assertThat(settled.commission()).isEqualByComparingTo(expected);
        assertThat(settled.net()).isEqualByComparingTo(new BigDecimal(base).subtract(new BigDecimal(expected)));
    }

    @Test
    @DisplayName("BR-20: the base never goes below zero when the refund exceeds the gross")
    void baseIsClampedAtZero() {
        CommissionCalculator.Settlement settled = CommissionCalculator.settle(
                new BigDecimal("10"), new BigDecimal("12"), THREE, CollectedBy.KHMERCRAFT);
        assertThat(settled.commission()).isEqualByComparingTo("0.00");
        assertThat(settled.net()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("PAYOUT-5: a partial refund is prorated by the store's share of the subtotal")
    void partialRefundIsProrated() {
        BigDecimal share = CommissionCalculator.proratedRefund(
                new BigDecimal("30"), new BigDecimal("40"), new BigDecimal("100"));
        assertThat(share).isEqualByComparingTo("12.00");
        CommissionCalculator.Settlement settled =
                CommissionCalculator.settle(new BigDecimal("40"), share, THREE, CollectedBy.KHMERCRAFT);
        assertThat(settled.commission()).isEqualByComparingTo("0.84");
        assertThat(settled.net()).isEqualByComparingTo("27.16");
    }

    @Test
    void proratedRefundRoundsHalfUpAndHandlesMissingInputs() {
        assertThat(CommissionCalculator.proratedRefund(new BigDecimal("10"), new BigDecimal("1"), new BigDecimal("3")))
                .isEqualByComparingTo("3.33");
        assertThat(CommissionCalculator.proratedRefund(new BigDecimal("10"), new BigDecimal("2"), new BigDecimal("3")))
                .isEqualByComparingTo("6.67");
        assertThat(CommissionCalculator.proratedRefund(null, BigDecimal.TEN, BigDecimal.TEN)).isEqualByComparingTo("0");
        assertThat(CommissionCalculator.proratedRefund(BigDecimal.ONE, BigDecimal.TEN, null)).isEqualByComparingTo("0");
        assertThat(CommissionCalculator.proratedRefund(BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO))
                .isEqualByComparingTo("0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ABA_PAYWAY", "ABA_DEMO", "STRIPE_SANDBOX"})
    @DisplayName("BR-21: online methods are collected by the platform")
    void onlineMethodsAreCollectedByPlatform(String method) {
        assertThat(CommissionCalculator.collectedBy(method)).contains(CollectedBy.KHMERCRAFT);
    }

    @Test
    void cashOnDeliveryIsCollectedBySellerAndOtherMethodsAreOutsideSettlement() {
        assertThat(CommissionCalculator.collectedBy("COD")).contains(CollectedBy.SELLER);
        assertThat(CommissionCalculator.collectedBy("CASH")).isEmpty();
        assertThat(CommissionCalculator.collectedBy(null)).isEmpty();
    }

    @Test
    @DisplayName("BR-22: only delivered, paid, non-POS, non-voided, not fully refunded orders are payable")
    void eligibility() {
        assertThat(CommissionCalculator.eligible("DELIVERED", "PAID", "MARKETPLACE", false, "NONE")).isTrue();
        assertThat(CommissionCalculator.eligible("DELIVERED", "PAID", "MARKETPLACE", false, "PARTIAL")).isTrue();
        assertThat(CommissionCalculator.eligible("SHIPPED", "PAID", "MARKETPLACE", false, "NONE")).isFalse();
        assertThat(CommissionCalculator.eligible("DELIVERED", "PENDING", "MARKETPLACE", false, "NONE")).isFalse();
        assertThat(CommissionCalculator.eligible("DELIVERED", "PAID", "POS", false, "NONE")).as("PAYOUT-7").isFalse();
        assertThat(CommissionCalculator.eligible("DELIVERED", "PAID", "MARKETPLACE", true, "NONE")).isFalse();
        assertThat(CommissionCalculator.eligible("DELIVERED", "PAID", "MARKETPLACE", false, "FULL")).as("PAYOUT-6").isFalse();
    }

    @Test
    void settleRequiresCollector() {
        assertThatThrownBy(() -> CommissionCalculator.settle(BigDecimal.ONE, BigDecimal.ZERO, THREE, null))
                .isInstanceOf(NullPointerException.class);
    }
}
