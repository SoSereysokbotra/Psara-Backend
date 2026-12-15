package dev.khmercraft.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One saved delivery address (spec §9 row 37, §20.16, §6.2 {@code user_addresses}).
 *
 * <p>At most one active address per user is the default; the partial unique index
 * {@code ux_address_default} enforces it. Delete is soft ({@code deleted_at}) because §9 row 37 asks
 * for it, and a soft-deleted row must not keep {@code is_default = true} or it would block the next
 * default.
 */
@Entity
@Table(name = "user_addresses")
public class UserAddress {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    /** Required by §20.16 on create; nullable only for rows that predate V4. */
    @Column(length = 60)
    private String label;

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    @Column(nullable = false, length = 30)
    private String phone;

    @Column(nullable = false, length = 80)
    private String province;

    @Column(nullable = false, length = 80)
    private String city;

    @Column(nullable = false, length = 300)
    private String address;

    @Column(length = 300)
    private String note;

    @Column(name = "is_default", nullable = false)
    private boolean defaultAddress;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected UserAddress() {
        // for JPA
    }

    private UserAddress(
            UUID id,
            UUID userId,
            String label,
            String fullName,
            String phone,
            String province,
            String city,
            String address,
            String note,
            boolean defaultAddress) {
        this.id = id;
        this.userId = userId;
        this.label = label;
        this.fullName = fullName;
        this.phone = phone;
        this.province = province;
        this.city = city;
        this.address = address;
        this.note = note;
        this.defaultAddress = defaultAddress;
    }

    public static UserAddress create(
            UUID id,
            UUID userId,
            String label,
            String fullName,
            String phone,
            String province,
            String city,
            String address,
            String note,
            boolean defaultAddress) {
        return new UserAddress(
                id, userId, label, fullName, phone, province, city, address, note, defaultAddress);
    }

    public void updateDetails(
            String label,
            String fullName,
            String phone,
            String province,
            String city,
            String address,
            String note) {
        this.label = label;
        this.fullName = fullName;
        this.phone = phone;
        this.province = province;
        this.city = city;
        this.address = address;
        this.note = note;
    }

    public void markDefault(boolean isDefault) {
        this.defaultAddress = isDefault;
    }

    /** Soft delete (§9 row 37); clearing the default keeps {@code ux_address_default} usable. */
    public void softDelete(Instant at) {
        this.deletedAt = at;
        this.defaultAddress = false;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getLabel() {
        return label;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public String getProvince() {
        return province;
    }

    public String getCity() {
        return city;
    }

    public String getAddress() {
        return address;
    }

    public String getNote() {
        return note;
    }

    public boolean isDefaultAddress() {
        return defaultAddress;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
