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

/**
 * One store's settled share of one delivered order (payable_ledger, §6.2). Balances are sums over
 * these rows; there is no stored running total (P9-T6). On-hold vs available comes from
 * {@code availableAt}, never from a stored flag.
 */
@Entity
@Table(name = "payable_ledger")
public class LedgerEntry {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "seller_user_id", nullable = false)
    private UUID sellerUserId;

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

    @Column(name = "order_subtotal", nullable = false, precision = 14, scale = 2)
    private BigDecimal orderSubtotal;

    @Column(name = "order_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal orderTotal;

    /** Order-level refunds known so far; only ever grows (refund events are increments). */
    @Column(name = "order_refunded", nullable = false, precision = 14, scale = 2)
    private BigDecimal orderRefunded;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal gross;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal refunded;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal commission;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal net;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LedgerStatus status;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected LedgerEntry() {
    }

    /** Snapshot of the order this line settles, fixed at accrual. */
    public record OrderShare(
            UUID orderId, String orderNumber, UUID storeId, UUID sellerUserId, String paymentMethod,
            CollectedBy collectedBy, Instant deliveredAt, BigDecimal orderSubtotal, BigDecimal orderTotal,
            BigDecimal gross) {
    }

    public LedgerEntry(UUID id, OrderShare share, Instant now) {
        this.id = id;
        this.storeId = share.storeId();
        this.sellerUserId = share.sellerUserId();
        this.orderId = share.orderId();
        this.orderNumber = share.orderNumber();
        this.paymentMethod = share.paymentMethod();
        this.collectedBy = share.collectedBy();
        this.deliveredAt = share.deliveredAt();
        this.orderSubtotal = share.orderSubtotal();
        this.orderTotal = share.orderTotal();
        this.gross = share.gross();
        this.orderRefunded = BigDecimal.ZERO;
        this.status = LedgerStatus.PENDING;
        this.createdAt = now;
    }

    /**
     * Re-settle an unpaid line under the current rate, hold window and the order's refunds so far
     * (legacy computes unpaid balances at the current rate; a payout freezes them, BR-28). A full
     * refund of the order takes the line out of every balance (BR-22).
     */
    public void resettle(BigDecimal orderRefunded, BigDecimal ratePercent, int holdDays, Instant now) {
        if (status != LedgerStatus.PENDING && status != LedgerStatus.REVERSED) {
            return;
        }
        this.orderRefunded = orderRefunded == null ? this.orderRefunded : this.orderRefunded.max(orderRefunded);
        BigDecimal storeRefund = CommissionCalculator.proratedRefund(this.orderRefunded, gross, orderSubtotal);
        CommissionCalculator.Settlement settled = CommissionCalculator.settle(gross, storeRefund, ratePercent, collectedBy);
        this.refunded = settled.refunded();
        this.commission = settled.commission();
        this.net = settled.net();
        this.status = this.orderRefunded.compareTo(orderTotal) >= 0 ? LedgerStatus.REVERSED : LedgerStatus.PENDING;
        this.availableAt = deliveredAt.plusSeconds(holdDays * 86_400L);
        this.updatedAt = now;
    }

    public boolean isAvailableAt(Instant now) {
        return !availableAt.isAfter(now);
    }

    public void lockInto(LedgerStatus lockedStatus, Instant now) {
        this.status = lockedStatus;
        this.updatedAt = now;
    }

    public BigDecimal getOrderRefunded() {
        return orderRefunded;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSellerUserId() {
        return sellerUserId;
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

    public LedgerStatus getStatus() {
        return status;
    }

    public Instant getAvailableAt() {
        return availableAt;
    }
}
