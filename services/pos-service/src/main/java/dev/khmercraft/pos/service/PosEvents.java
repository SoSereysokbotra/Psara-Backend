package dev.khmercraft.pos.service;

import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.pos.domain.PosOrder;
import dev.khmercraft.pos.domain.PosOrderLine;
import dev.khmercraft.pos.domain.PosRefund;
import dev.khmercraft.pos.domain.PosRefundLine;
import dev.khmercraft.pos.domain.PosShift;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * POS events through the outbox, in the caller's transaction (A-14; spec Appendix A). There is no order
 * event: a POS sale is not a marketplace order and never reaches settlement (BR-22). The keys name the
 * record, so a retried write never publishes twice.
 */
@Component
public class PosEvents {

    public static final String SALE_COMPLETED = "pos.sale.completed.v1";
    public static final String REFUND_COMPLETED = "pos.refund.completed.v1";
    public static final String SHIFT_CLOSED = "pos.shift.closed.v1";

    private final Outbox outbox;

    public PosEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    public record SaleLine(UUID productId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    public record SaleCompletedData(
            UUID posOrderId, String orderNumber, UUID storeId, UUID shiftId, BigDecimal total, String paymentMethod,
            List<SaleLine> lines) {
    }

    /** {@code returnToInventory} lines are put back on the shelf by catalog-service (Q-104). */
    public record RefundLine(UUID productId, int quantity, BigDecimal lineTotal, boolean returnToInventory) {
    }

    public record RefundCompletedData(
            UUID refundId, UUID posOrderId, UUID storeId, BigDecimal amount, String refundMethod, List<RefundLine> lines) {
    }

    public record ShiftClosedData(
            UUID shiftId, UUID storeId, BigDecimal expectedCash, BigDecimal actualCash, BigDecimal variance) {
    }

    void saleCompleted(PosOrder order, List<PosOrderLine> lines) {
        List<SaleLine> sold = lines.stream()
                .map(line -> new SaleLine(line.getProductId(), line.getQuantity(), line.getUnitPrice(), line.getLineTotal()))
                .toList();
        outbox.append(new OutboxMessage("pos-order", order.getId(), SALE_COMPLETED,
                new SaleCompletedData(order.getId(), order.getOrderNumber(), order.getStoreId(), order.getShiftId(),
                        order.getTotalAmount(), order.getPaymentMethod().name(), sold),
                "pos-order:" + order.getId() + ":completed"));
    }

    void refundCompleted(PosRefund refund, List<PosRefundLine> lines) {
        List<RefundLine> returned = lines.stream()
                .map(line -> new RefundLine(line.getProductId(), line.getQuantity(), line.getLineTotal(),
                        line.isReturnToInventory()))
                .toList();
        outbox.append(new OutboxMessage("pos-order", refund.getOrderId(), REFUND_COMPLETED,
                new RefundCompletedData(refund.getId(), refund.getOrderId(), refund.getStoreId(), refund.getAmount(),
                        refund.getRefundMethod().name(), returned),
                "pos-refund:" + refund.getId() + ":completed"));
    }

    void shiftClosed(PosShift shift) {
        outbox.append(new OutboxMessage("pos-shift", shift.getId(), SHIFT_CLOSED,
                new ShiftClosedData(shift.getId(), shift.getStoreId(), shift.getExpectedCash(), shift.getActualCash(),
                        shift.getVariance()),
                "pos-shift:" + shift.getId() + ":closed"));
    }
}
