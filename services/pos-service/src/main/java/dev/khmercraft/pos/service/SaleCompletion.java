package dev.khmercraft.pos.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.pos.client.CatalogClient;
import dev.khmercraft.pos.client.CatalogClient.StockLine;
import dev.khmercraft.pos.domain.PosOrder;
import dev.khmercraft.pos.domain.PosOrderLine;
import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.domain.ShiftReconciliation;
import dev.khmercraft.pos.repo.PosOrderLineRepository;
import dev.khmercraft.pos.repo.PosOrderRepository;
import dev.khmercraft.pos.repo.PosShiftRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Completes a KHQR sale once its payment is confirmed (POS-4): only then is stock taken and the sale counted
 * in its shift. Stock is reserved first, outside the transaction, and given back if the sale cannot be
 * saved (A-6). Idempotent: a paid or voided sale is left as it is, and catalog keys the reserve by sale id.
 */
@Component
public class SaleCompletion {

    private static final Logger log = LoggerFactory.getLogger(SaleCompletion.class);

    private final PosOrderRepository orders;
    private final PosOrderLineRepository lines;
    private final PosShiftRepository shifts;
    private final CatalogClient catalog;
    private final PosEvents events;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public SaleCompletion(PosOrderRepository orders, PosOrderLineRepository lines, PosShiftRepository shifts,
            CatalogClient catalog, PosEvents events, Clock clock, PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.lines = lines;
        this.shifts = shifts;
        this.catalog = catalog;
        this.events = events;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Takes the stock and marks the sale paid. {@code 409 INSUFFICIENT_STOCK} or {@code PRODUCT_UNAVAILABLE}
     * when the goods are gone; the sale then stays {@code PENDING} so the cashier can void it (Q-103).
     */
    public PosOrder complete(UUID orderId) {
        PosOrder pending = orders.findById(orderId).orElseThrow();
        if (pending.isPaid() || pending.isVoided()) {
            return pending;
        }
        List<PosOrderLine> sold = lines.findByOrderIdOrderByIdAsc(orderId);
        catalog.reserve(orderId, sold.stream().map(line -> new StockLine(line.getProductId(), line.getQuantity())).toList());
        PosOrder completed;
        try {
            completed = transaction.execute(tx -> {
                PosOrder order = orders.lockById(orderId).orElseThrow();
                if (order.isPaid() || order.isVoided()) {
                    return order;
                }
                Instant now = clock.instant();
                order.markPaid(now);
                PosShift shift = shifts.lockById(order.getShiftId()).orElseThrow();
                // A KHQR payment moves no cash, so a shift closed meanwhile still reconciles.
                shift.apply(ShiftReconciliation.sale(shift.drawer(), order.getPaymentMethod(), order.getTotalAmount()), now);
                events.saleCompleted(order, sold);
                return order;
            });
        } catch (RuntimeException failed) {
            log.warn("KHQR sale {} could not be completed; giving its stock back", orderId);
            catalog.releaseQuietly(orderId);
            throw failed;
        }
        if (completed.isVoided() && !completed.isPaid()) {
            // Voided while its stock was being taken: the void wins and the stock goes back.
            catalog.releaseQuietly(orderId);
        }
        return completed;
    }

    /** As {@link #complete}, for a status check: a refusal leaves the sale pending and is only logged. */
    public void completeQuietly(UUID orderId) {
        try {
            complete(orderId);
        } catch (PlatformException refused) {
            log.warn("Paid KHQR sale {} stays pending: {}", orderId, refused.errorCode());
        }
    }
}
