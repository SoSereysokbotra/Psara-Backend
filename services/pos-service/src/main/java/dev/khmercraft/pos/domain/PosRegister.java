package dev.khmercraft.pos.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A till in a store (§6.2 {@code pos_registers}); register numbers are unique per store (POS-10). */
@Entity
@Table(name = "pos_registers")
public class PosRegister {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "register_number", nullable = false, length = 40)
    private String registerNumber;

    @Column(length = 120)
    private String location;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PosRegisterStatus status;

    @Column(name = "current_shift_id")
    private UUID currentShiftId;

    @Column(name = "current_cashier_id")
    private UUID currentCashierId;

    /** The legacy settings object as JSON text; the service reads and merges it. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String settings;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PosRegister() {
    }

    public PosRegister(UUID id, UUID storeId, String name, String registerNumber, String location, String settings,
            Instant now) {
        this.id = id;
        this.storeId = storeId;
        this.name = name;
        this.registerNumber = registerNumber;
        this.location = location;
        this.status = PosRegisterStatus.ACTIVE;
        this.settings = settings;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Only the given values change; a null keeps the current one (legacy PATCH). */
    public void update(String newName, String newLocation, PosRegisterStatus newStatus, String newSettings, Instant now) {
        if (newName != null) {
            this.name = newName;
        }
        if (newLocation != null) {
            this.location = newLocation;
        }
        if (newStatus != null) {
            this.status = newStatus;
        }
        if (newSettings != null) {
            this.settings = newSettings;
        }
        this.updatedAt = now;
    }

    public void shiftOpened(UUID shiftId, UUID cashierId, Instant now) {
        this.currentShiftId = shiftId;
        this.currentCashierId = cashierId;
        this.updatedAt = now;
    }

    public void shiftClosed(Instant now) {
        this.currentShiftId = null;
        this.currentCashierId = null;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getName() {
        return name;
    }

    public String getRegisterNumber() {
        return registerNumber;
    }

    public String getLocation() {
        return location;
    }

    public PosRegisterStatus getStatus() {
        return status;
    }

    public UUID getCurrentShiftId() {
        return currentShiftId;
    }

    public UUID getCurrentCashierId() {
        return currentCashierId;
    }

    public String getSettings() {
        return settings;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
