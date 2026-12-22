package dev.khmercraft.payout.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One {@code payment.refunded.v1} event, kept so refunds count once whatever order events arrive in. */
@Entity
@Table(name = "order_refunds")
public class OrderRefund {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "refunded_at", nullable = false)
    private Instant refundedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OrderRefund() {
    }

    public OrderRefund(UUID id, UUID eventId, UUID orderId, BigDecimal amount, Instant refundedAt, Instant now) {
        this.id = id;
        this.eventId = eventId;
        this.orderId = orderId;
        this.amount = amount;
        this.refundedAt = refundedAt;
        this.createdAt = now;
    }

    public BigDecimal getAmount() {
        return amount;
    }
}
