package dev.khmercraft.pos.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The cash drawer of one shift (§20.10, P11-T4). Pure: every change returns a new {@link Drawer}.
 *
 * <p>{@code expectedCash = startingCash + cashSales + cashIn − cashOut − refundsTotal}, where
 * {@code refundsTotal} is the money paid back <em>out of the drawer</em>: a KHQR or store-credit refund
 * never touches the cash (Q-105). Each change moves {@code expectedCash} by exactly its cash effect, so
 * the formula holds after every step. An {@code ADJUSTMENT} rewrites {@code expectedCash} directly to the
 * formula plus the adjustment amount, as the legacy POS did (Q-105); later steps move it from there.
 * {@code variance = actualCash − expectedCash}.
 */
public final class ShiftReconciliation {

    private static final int SCALE = 2;

    private ShiftReconciliation() {
    }

    /** The money columns of {@code pos_shifts}, all at scale 2. */
    public record Drawer(
            BigDecimal startingCash,
            BigDecimal cashSales,
            BigDecimal khqrSales,
            BigDecimal totalSales,
            BigDecimal cashIn,
            BigDecimal cashOut,
            BigDecimal refundsTotal,
            BigDecimal expectedCash) {

        public Drawer {
            startingCash = money(startingCash);
            cashSales = money(cashSales);
            khqrSales = money(khqrSales);
            totalSales = money(totalSales);
            cashIn = money(cashIn);
            cashOut = money(cashOut);
            refundsTotal = money(refundsTotal);
            expectedCash = money(expectedCash);
        }
    }

    /** A drawer that holds the counted float and nothing else. */
    public static Drawer open(BigDecimal startingCash) {
        BigDecimal start = money(startingCash);
        return new Drawer(start, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, start);
    }

    /** The spec formula, without any adjustment. */
    public static BigDecimal formula(Drawer drawer) {
        return money(drawer.startingCash()
                .add(drawer.cashSales())
                .add(drawer.cashIn())
                .subtract(drawer.cashOut())
                .subtract(drawer.refundsTotal()));
    }

    /** A paid sale: cash goes into the drawer, KHQR goes to the bank. */
    public static Drawer sale(Drawer drawer, PosPaymentMethod method, BigDecimal total) {
        BigDecimal amount = money(total);
        if (method == PosPaymentMethod.POS_CASH) {
            return new Drawer(drawer.startingCash(), drawer.cashSales().add(amount), drawer.khqrSales(),
                    drawer.totalSales().add(amount), drawer.cashIn(), drawer.cashOut(), drawer.refundsTotal(),
                    drawer.expectedCash().add(amount));
        }
        return new Drawer(drawer.startingCash(), drawer.cashSales(), drawer.khqrSales().add(amount),
                drawer.totalSales().add(amount), drawer.cashIn(), drawer.cashOut(), drawer.refundsTotal(),
                drawer.expectedCash());
    }

    /** Undoes {@link #sale} for a voided paid sale. */
    public static Drawer voidSale(Drawer drawer, PosPaymentMethod method, BigDecimal total) {
        return sale(drawer, method, money(total).negate());
    }

    /** Only a cash refund leaves the drawer. */
    public static Drawer refund(Drawer drawer, PosRefundMethod method, BigDecimal amount) {
        if (method != PosRefundMethod.CASH) {
            return drawer;
        }
        BigDecimal paid = money(amount);
        return new Drawer(drawer.startingCash(), drawer.cashSales(), drawer.khqrSales(), drawer.totalSales(),
                drawer.cashIn(), drawer.cashOut(), drawer.refundsTotal().add(paid), drawer.expectedCash().subtract(paid));
    }

    /** A cash movement; amounts are positive (§21.4 {@code CHECK (amount > 0)}). */
    public static Drawer movement(Drawer drawer, PosCashMovementType type, BigDecimal amount) {
        BigDecimal value = money(amount);
        if (type == PosCashMovementType.IN) {
            return new Drawer(drawer.startingCash(), drawer.cashSales(), drawer.khqrSales(), drawer.totalSales(),
                    drawer.cashIn().add(value), drawer.cashOut(), drawer.refundsTotal(), drawer.expectedCash().add(value));
        }
        if (type == PosCashMovementType.OUT) {
            return new Drawer(drawer.startingCash(), drawer.cashSales(), drawer.khqrSales(), drawer.totalSales(),
                    drawer.cashIn(), drawer.cashOut().add(value), drawer.refundsTotal(),
                    drawer.expectedCash().subtract(value));
        }
        return new Drawer(drawer.startingCash(), drawer.cashSales(), drawer.khqrSales(), drawer.totalSales(),
                drawer.cashIn(), drawer.cashOut(), drawer.refundsTotal(), formula(drawer).add(value));
    }

    /** Positive when the drawer holds more than expected, negative when cash is missing. */
    public static BigDecimal variance(BigDecimal actualCash, BigDecimal expectedCash) {
        return money(actualCash).subtract(money(expectedCash));
    }

    private static BigDecimal money(BigDecimal value) {
        return Objects.requireNonNull(value, "amount").setScale(SCALE, RoundingMode.HALF_UP);
    }
}
