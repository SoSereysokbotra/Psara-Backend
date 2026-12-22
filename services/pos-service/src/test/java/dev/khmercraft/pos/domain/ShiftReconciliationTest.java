package dev.khmercraft.pos.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.khmercraft.pos.domain.ShiftReconciliation.Drawer;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The drawer formula of §20.10, checked against an independent sum after each step (P11-T4, Q-105). */
class ShiftReconciliationTest {

    record Step(String name, UnaryOperator<Drawer> change, String expected) {

        @Override
        public String toString() {
            return name;
        }
    }

    static List<Step> steps() {
        return List.of(
                new Step("cash sale", d -> ShiftReconciliation.sale(d, PosPaymentMethod.POS_CASH, money("25.00")), "125.00"),
                new Step("KHQR sale stays out of the drawer", d -> ShiftReconciliation.sale(d, PosPaymentMethod.POS_KHQR,
                        money("40.00")), "100.00"),
                new Step("cash in", d -> ShiftReconciliation.movement(d, PosCashMovementType.IN, money("10.00")), "110.00"),
                new Step("cash out", d -> ShiftReconciliation.movement(d, PosCashMovementType.OUT, money("7.50")), "92.50"),
                new Step("cash refund", d -> ShiftReconciliation.refund(d, PosRefundMethod.CASH, money("5.00")), "95.00"),
                new Step("KHQR refund stays out of the drawer", d -> ShiftReconciliation.refund(d, PosRefundMethod.KHQR,
                        money("5.00")), "100.00"),
                new Step("store credit stays out of the drawer", d -> ShiftReconciliation.refund(d,
                        PosRefundMethod.STORE_CREDIT, money("5.00")), "100.00"),
                new Step("void of a cash sale", d -> ShiftReconciliation.voidSale(
                        ShiftReconciliation.sale(d, PosPaymentMethod.POS_CASH, money("9.99")), PosPaymentMethod.POS_CASH,
                        money("9.99")), "100.00"),
                new Step("void of a KHQR sale", d -> ShiftReconciliation.voidSale(
                        ShiftReconciliation.sale(d, PosPaymentMethod.POS_KHQR, money("9.99")), PosPaymentMethod.POS_KHQR,
                        money("9.99")), "100.00"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("steps")
    void eachStepMovesExpectedCashByItsCashEffectAndKeepsTheFormula(Step step) {
        Drawer after = step.change().apply(ShiftReconciliation.open(money("100")));

        assertThat(after.expectedCash()).isEqualByComparingTo(step.expected());
        assertThat(after.expectedCash()).isEqualByComparingTo(independentFormula(after));
        assertThat(after.totalSales()).isEqualByComparingTo(after.cashSales().add(after.khqrSales()));
    }

    @Test
    void aWholeShiftEndsWithTheFormulaAndAVariance() {
        Drawer drawer = ShiftReconciliation.open(new BigDecimal("50"));
        drawer = ShiftReconciliation.sale(drawer, PosPaymentMethod.POS_CASH, money("12.345"));
        drawer = ShiftReconciliation.sale(drawer, PosPaymentMethod.POS_KHQR, money("30"));
        drawer = ShiftReconciliation.movement(drawer, PosCashMovementType.IN, money("20"));
        drawer = ShiftReconciliation.movement(drawer, PosCashMovementType.OUT, money("15"));
        drawer = ShiftReconciliation.refund(drawer, PosRefundMethod.CASH, money("2.35"));

        assertThat(drawer.cashSales()).isEqualByComparingTo("12.35");
        assertThat(drawer.khqrSales()).isEqualByComparingTo("30.00");
        assertThat(drawer.totalSales()).isEqualByComparingTo("42.35");
        assertThat(drawer.refundsTotal()).isEqualByComparingTo("2.35");
        assertThat(drawer.expectedCash()).isEqualByComparingTo("65.00").isEqualByComparingTo(independentFormula(drawer));
        assertThat(ShiftReconciliation.variance(money("63.50"), drawer.expectedCash())).isEqualByComparingTo("-1.50");
        assertThat(ShiftReconciliation.variance(money("66"), drawer.expectedCash())).isEqualByComparingTo("1.00");
        assertThat(ShiftReconciliation.variance(money("65"), drawer.expectedCash())).isEqualByComparingTo("0.00");
    }

    @Test
    void anAdjustmentResetsExpectedCashToTheFormulaPlusTheAmountAndLaterStepsMoveFromThere() {
        Drawer drawer = ShiftReconciliation.sale(ShiftReconciliation.open(money("100")), PosPaymentMethod.POS_CASH,
                money("20"));
        Drawer adjusted = ShiftReconciliation.movement(drawer, PosCashMovementType.ADJUSTMENT, money("3.00"));

        assertThat(adjusted.expectedCash()).isEqualByComparingTo("123.00");
        assertThat(adjusted.cashIn()).isEqualByComparingTo("0.00");
        assertThat(adjusted.cashOut()).isEqualByComparingTo("0.00");
        Drawer after = ShiftReconciliation.movement(adjusted, PosCashMovementType.OUT, money("10"));
        assertThat(after.expectedCash()).isEqualByComparingTo("113.00");
        assertThat(ShiftReconciliation.movement(after, PosCashMovementType.ADJUSTMENT, money("0.50")).expectedCash())
                .as("a second adjustment replaces the first").isEqualByComparingTo("110.50");
    }

    @Test
    void moneyIsHalfUpAtScaleTwoAndRequired() {
        assertThat(ShiftReconciliation.open(new BigDecimal("0.005")).startingCash()).isEqualTo(new BigDecimal("0.01"));
        assertThat(ShiftReconciliation.formula(ShiftReconciliation.open(BigDecimal.TEN))).isEqualTo(new BigDecimal("10.00"));
        assertThatThrownBy(() -> ShiftReconciliation.open(null)).isInstanceOf(NullPointerException.class);
    }

    private static BigDecimal independentFormula(Drawer d) {
        return d.startingCash().add(d.cashSales()).add(d.cashIn()).subtract(d.cashOut()).subtract(d.refundsTotal());
    }

    private static BigDecimal money(String value) {
        return new BigDecimal(value);
    }
}
