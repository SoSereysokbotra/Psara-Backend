package dev.khmercraft.payout.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * A store's unpaid balance, derived from its open ledger lines every time it is read; no running
 * total is stored anywhere (P9-T6). {@code available} may be negative: the seller owes commission
 * on cash-on-delivery orders (BR-21).
 */
public record StoreBalance(
        UUID storeId,
        BigDecimal available,
        List<LedgerEntry> availableLines,
        BigDecimal onHold,
        List<LedgerEntry> onHoldLines,
        BigDecimal grossSales,
        BigDecimal commission) {

    public StoreBalance {
        availableLines = List.copyOf(availableLines);
        onHoldLines = List.copyOf(onHoldLines);
    }

    public static StoreBalance empty(UUID storeId) {
        return new StoreBalance(storeId, zero(), List.of(), zero(), List.of(), zero(), zero());
    }

    /** Splits open lines into available (hold window over at {@code now}) and on hold (BR-23). */
    public static StoreBalance of(UUID storeId, Collection<LedgerEntry> openLines, Instant now) {
        List<LedgerEntry> ready = new ArrayList<>();
        List<LedgerEntry> held = new ArrayList<>();
        BigDecimal available = zero();
        BigDecimal onHold = zero();
        BigDecimal grossSales = zero();
        BigDecimal commission = zero();
        List<LedgerEntry> sorted = openLines.stream()
                .filter(line -> line.getStatus() == LedgerStatus.PENDING)
                .sorted(Comparator.comparing(LedgerEntry::getDeliveredAt).reversed())
                .toList();
        for (LedgerEntry line : sorted) {
            if (line.isAvailableAt(now)) {
                ready.add(line);
                available = available.add(line.getNet());
            } else {
                held.add(line);
                onHold = onHold.add(line.getNet());
            }
            grossSales = grossSales.add(line.getGross()).subtract(line.getRefunded());
            commission = commission.add(line.getCommission());
        }
        return new StoreBalance(storeId, available, ready, onHold, held, grossSales, commission);
    }

    public int readyOrders() {
        return availableLines.size();
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }
}
