package dev.khmercraft.pos.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Goods taken back from a POS sale (§21.4 {@code pos_refunds}); one completed refund per sale (POS-5). */
@Entity
@Table(name = "pos_refunds")
public class PosRefund {

    @Id
    private UUID id;

    @Column(name = "refund_number", nullable = false, length = 40)
    private String refundNumber;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "shift_id", nullable = false)
    private UUID shiftId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "refund_method", nullable = false, length = 20)
    private PosRefundMethod refundMethod;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "cashier_name", nullable = false, length = 160)
    private String cashierName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PosRefund() {
    }

    public PosRefund(UUID id, String refundNumber, PosOrder order, UUID shiftId, BigDecimal amount, String reason,
            PosRefundMethod refundMethod, UUID createdBy, String cashierName, Instant now) {
        this.id = id;
        this.refundNumber = refundNumber;
        this.orderId = order.getId();
        this.storeId = order.getStoreId();
        this.shiftId = shiftId;
        this.amount = amount;
        this.reason = reason;
        this.refundMethod = refundMethod;
        this.status = "COMPLETED";
        this.createdBy = createdBy;
        this.cashierName = cashierName;
        this.createdAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getRefundNumber() {
        return refundNumber;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getShiftId() {
        return shiftId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getReason() {
        return reason;
    }

    public PosRefundMethod getRefundMethod() {
        return refundMethod;
    }

    public String getStatus() {
        return status;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public String getCashierName() {
        return cashierName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
