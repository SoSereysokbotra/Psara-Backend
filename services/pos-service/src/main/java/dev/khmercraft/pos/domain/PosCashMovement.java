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

/** Cash put in, taken out or recounted during a shift (§21.4 {@code pos_cash_movements}). */
@Entity
@Table(name = "pos_cash_movements")
public class PosCashMovement {

    @Id
    private UUID id;

    @Column(name = "shift_id", nullable = false)
    private UUID shiftId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private PosCashMovementType type;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 300)
    private String reason;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "cashier_name", length = 160)
    private String cashierName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PosCashMovement() {
    }

    public PosCashMovement(UUID id, UUID shiftId, PosCashMovementType type, BigDecimal amount, String reason,
            UUID createdBy, String cashierName, Instant createdAt) {
        this.id = id;
        this.shiftId = shiftId;
        this.type = type;
        this.amount = amount;
        this.reason = reason;
        this.createdBy = createdBy;
        this.cashierName = cashierName;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getShiftId() {
        return shiftId;
    }

    public PosCashMovementType getType() {
        return type;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getReason() {
        return reason;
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
