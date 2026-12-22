package dev.khmercraft.payout.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One order's store share inside a payout, frozen at creation (BR-28). ACTIVE lines guard BR-24. */
@Entity
@Table(name = "payout_lines")
public class PayoutLine {

    @Id
    private UUID id;

    @Column(name = "payout_id", nullable = false)
    private UUID payoutId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "order_number", nullable = false, length = 20)
    private String orderNumber;

    @Column(name = "payment_method", nullable = false, length = 20)
    private String paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "collected_by", nullable = false, length = 20)
    private CollectedBy collectedBy;

    @Column(name = "delivered_at", nullable = false)
    private Instant deliveredAt;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal gross;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal refunded;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal commission;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal net;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PayoutLineStatus status;

    protected PayoutLine() {
    }

    public PayoutLine(UUID id, UUID payoutId, LedgerEntry entry) {
        this.id = id;
        this.payoutId = payoutId;
        this.storeId = entry.getStoreId();
        this.orderId = entry.getOrderId();
        this.orderNumber = entry.getOrderNumber();
        this.paymentMethod = entry.getPaymentMethod();
        this.collectedBy = entry.getCollectedBy();
        this.deliveredAt = entry.getDeliveredAt();
        this.gross = entry.getGross();
        this.refunded = entry.getRefunded();
        this.commission = entry.getCommission();
        this.net = entry.getNet();
        this.status = PayoutLineStatus.ACTIVE;
    }

    public void release() {
        this.status = PayoutLineStatus.RELEASED;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public CollectedBy getCollectedBy() {
        return collectedBy;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public BigDecimal getGross() {
        return gross;
    }

    public BigDecimal getRefunded() {
        return refunded;
    }

    public BigDecimal getCommission() {
        return commission;
    }

    public BigDecimal getNet() {
        return net;
    }

    public PayoutLineStatus getStatus() {
        return status;
    }
}
