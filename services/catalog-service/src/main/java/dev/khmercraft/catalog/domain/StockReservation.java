package dev.khmercraft.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "stock_reservations")
public class StockReservation {

    @Id
    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private StockReservationStatus status;

    @Column(name = "lines_json", nullable = false, columnDefinition = "TEXT")
    private String linesJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "released_at")
    private Instant releasedAt;

    protected StockReservation() {
    }

    public StockReservation(UUID orderId, StockReservationStatus status, String linesJson, Instant createdAt) {
        this.orderId = Objects.requireNonNull(orderId, "orderId must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.linesJson = Objects.requireNonNull(linesJson, "linesJson must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public UUID getOrderId() {
        return orderId;
    }

    public StockReservationStatus getStatus() {
        return status;
    }

    public String getLinesJson() {
        return linesJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReleasedAt() {
        return releasedAt;
    }

    public void markReleased(Instant releasedAt) {
        this.status = StockReservationStatus.RELEASED;
        this.releasedAt = Objects.requireNonNull(releasedAt, "releasedAt must not be null");
    }
}
