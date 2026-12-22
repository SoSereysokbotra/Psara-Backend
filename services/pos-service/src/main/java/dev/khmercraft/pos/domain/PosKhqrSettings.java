package dev.khmercraft.pos.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A store's own Bakong account for POS KHQR (§20.10; legacy {@code store.posKhqr}, Q-103). */
@Entity
@Table(name = "pos_khqr_settings")
public class PosKhqrSettings {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "bakong_account_id", nullable = false, length = 48)
    private String bakongAccountId;

    @Column(name = "merchant_name", nullable = false, length = 25)
    private String merchantName;

    @Column(length = 15)
    private String city;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PosKhqrSettings() {
    }

    public PosKhqrSettings(UUID storeId) {
        this.storeId = storeId;
    }

    public void set(String account, String merchant, String newCity, UUID by, Instant now) {
        this.bakongAccountId = account;
        this.merchantName = merchant;
        this.city = newCity;
        this.updatedBy = by;
        this.updatedAt = now;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getBakongAccountId() {
        return bakongAccountId;
    }

    public String getMerchantName() {
        return merchantName;
    }

    public String getCity() {
        return city;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
