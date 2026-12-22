package dev.khmercraft.payout.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A store's bank/wallet account for payouts (§6.2); any edit needs a fresh admin check. */
@Entity
@Table(name = "payout_accounts")
public class PayoutAccount {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24, unique = true)
    private String legacyId;

    @Column(name = "store_id", nullable = false, unique = true)
    private UUID storeId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PayoutMethod method;

    @Column(name = "bank_name", length = 80)
    private String bankName;

    @Column(name = "account_name", nullable = false, length = 120)
    private String accountName;

    @Column(name = "account_number", nullable = false, length = 40)
    private String accountNumber;

    @Column(length = 30)
    private String phone;

    @Column(name = "khqr_image_url")
    private String khqrImageUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private PayoutAccountStatus status;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verified_by")
    private UUID verifiedBy;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PayoutAccount() {
    }

    public PayoutAccount(UUID id, UUID storeId, Instant now) {
        this.id = id;
        this.storeId = storeId;
        this.createdAt = now;
    }

    /** Store the seller's details; any change resets verification (P9-T7). */
    public void update(
            UUID ownerId, PayoutMethod method, String bankName, String accountName, String accountNumber,
            String phone, String khqrImageUrl, Instant now) {
        this.userId = ownerId;
        this.method = method;
        this.bankName = method == PayoutMethod.OTHER_BANK ? bankName : null;
        this.accountName = accountName;
        this.accountNumber = accountNumber;
        this.phone = phone;
        this.khqrImageUrl = khqrImageUrl;
        this.status = PayoutAccountStatus.PENDING_VERIFICATION;
        this.verifiedAt = null;
        this.verifiedBy = null;
        this.rejectionReason = null;
        this.updatedAt = now;
    }

    /** Admin decision: VERIFIED records who and when; REJECTED records why. */
    public void review(PayoutAccountStatus decision, UUID adminId, String reason, Instant now) {
        this.status = decision;
        boolean verified = decision == PayoutAccountStatus.VERIFIED;
        this.verifiedAt = verified ? now : null;
        this.verifiedBy = verified ? adminId : null;
        this.rejectionReason = decision == PayoutAccountStatus.REJECTED ? reason : null;
        this.updatedAt = now;
    }

    public AccountSnapshot snapshot() {
        return new AccountSnapshot(method.name(), bankName, accountName, accountNumber);
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public void setLegacyId(String legacyId) {
        this.legacyId = legacyId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public PayoutMethod getMethod() {
        return method;
    }

    public String getBankName() {
        return bankName;
    }

    public String getAccountName() {
        return accountName;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public String getPhone() {
        return phone;
    }

    public String getKhqrImageUrl() {
        return khqrImageUrl;
    }

    public PayoutAccountStatus getStatus() {
        return status;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
