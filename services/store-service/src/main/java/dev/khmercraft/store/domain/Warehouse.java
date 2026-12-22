package dev.khmercraft.store.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "warehouses")
public class Warehouse {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(nullable = false, length = 20)
    private String type = "SHOP";

    @Column(nullable = false, length = 80)
    private String province;

    @Column(length = 80)
    private String district;

    @Column(length = 80)
    private String commune;

    @Column(name = "address_line", length = 200)
    private String addressLine;

    @Column(length = 300)
    private String notes;

    @Column(name = "contact_name", length = 100)
    private String contactName;

    @Column(name = "phone_number", length = 30)
    private String phoneNumber;

    @Column(name = "opening_hours", length = 120)
    private String openingHours;

    @Column(name = "is_default", nullable = false)
    private boolean isDefault;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Warehouse() {
    }

    public Warehouse(
            UUID id,
            UUID storeId,
            String name,
            String type,
            String province,
            String district,
            String commune,
            String addressLine,
            String notes,
            String contactName,
            String phoneNumber,
            String openingHours,
            boolean isDefault,
            Instant now) {
        this.id = id;
        this.storeId = storeId;
        this.name = name;
        this.type = type;
        this.province = province;
        this.district = district;
        this.commune = commune;
        this.addressLine = addressLine;
        this.notes = notes;
        this.contactName = contactName;
        this.phoneNumber = phoneNumber;
        this.openingHours = openingHours;
        this.isDefault = isDefault;
        this.isActive = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(
            String name,
            String type,
            String province,
            String district,
            String commune,
            String addressLine,
            String notes,
            String contactName,
            String phoneNumber,
            String openingHours,
            boolean isDefault,
            boolean isActive,
            Instant now) {
        this.name = name;
        this.type = type;
        this.province = province;
        this.district = district;
        this.commune = commune;
        this.addressLine = addressLine;
        this.notes = notes;
        this.contactName = contactName;
        this.phoneNumber = phoneNumber;
        this.openingHours = openingHours;
        this.isDefault = isDefault;
        this.isActive = isActive;
        this.updatedAt = now;
    }

    public void clearDefault(Instant now) {
        this.isDefault = false;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getName() {
        return name;
    }

    public String getType() {
        return type;
    }

    public String getProvince() {
        return province;
    }

    public String getDistrict() {
        return district;
    }

    public String getCommune() {
        return commune;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public String getNotes() {
        return notes;
    }

    public String getContactName() {
        return contactName;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public String getOpeningHours() {
        return openingHours;
    }

    public boolean isDefault() {
        return isDefault;
    }

    public boolean isActive() {
        return isActive;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
