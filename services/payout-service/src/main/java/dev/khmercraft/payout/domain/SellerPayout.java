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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A store's ready balance locked into one payout (§6.2). Its amounts and account never change (BR-28). */
@Entity
@Table(name = "seller_payouts")
public class SellerPayout {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24, unique = true)
    private String legacyId;

    @Column(name = "payout_number", nullable = false, unique = true, length = 40)
    private String payoutNumber;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "store_name", nullable = false, length = 160)
    private String storeName;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, columnDefinition = "bpchar(3)")
    private String currency;

    @Column(name = "commission_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal commissionRate;

    @Column(name = "gross_sales", nullable = false, precision = 14, scale = 2)
    private BigDecimal grossSales;

    @Column(name = "commission_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal commissionTotal;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "account_snapshot", nullable = false, columnDefinition = "jsonb")
    private AccountSnapshot accountSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PayoutStatus status;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(length = 120)
    private String reference;

    @Column(name = "proof_url")
    private String proofUrl;

    @Column(length = 500)
    private String note;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "paid_by")
    private UUID paidBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason", length = 500)
    private String cancelReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SellerPayout() {
    }

    /** The totals and account frozen at creation (BR-28). */
    public record Terms(
            BigDecimal amount, BigDecimal commissionRate, BigDecimal grossSales, BigDecimal commissionTotal,
            AccountSnapshot account) {
    }

    public SellerPayout(
            UUID id, String payoutNumber, UUID storeId, String storeName, UUID userId, Terms terms, UUID createdBy,
            Instant now) {
        this.id = id;
        this.payoutNumber = payoutNumber;
        this.storeId = storeId;
        this.storeName = storeName;
        this.userId = userId;
        this.amount = terms.amount();
        this.currency = "USD";
        this.commissionRate = terms.commissionRate();
        this.grossSales = terms.grossSales();
        this.commissionTotal = terms.commissionTotal();
        this.accountSnapshot = terms.account();
        this.status = PayoutStatus.PENDING;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void markPaid(UUID adminId, String reference, String proofUrl, String note, Instant now) {
        this.status = PayoutStatus.PAID;
        this.paidBy = adminId;
        this.reference = reference;
        this.proofUrl = proofUrl;
        this.note = note;
        this.paidAt = now;
        this.updatedAt = now;
    }

    public void cancel(String reason, Instant now) {
        this.status = PayoutStatus.CANCELLED;
        this.cancelReason = reason;
        this.cancelledAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public void setLegacyId(String legacyId) {
        this.legacyId = legacyId;
    }

    public String getPayoutNumber() {
        return payoutNumber;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getStoreName() {
        return storeName;
    }

    public UUID getUserId() {
        return userId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getCommissionRate() {
        return commissionRate;
    }

    public BigDecimal getGrossSales() {
        return grossSales;
    }

    public BigDecimal getCommissionTotal() {
        return commissionTotal;
    }

    public AccountSnapshot getAccountSnapshot() {
        return accountSnapshot;
    }

    public PayoutStatus getStatus() {
        return status;
    }

    public String getReference() {
        return reference;
    }

    public String getProofUrl() {
        return proofUrl;
    }

    public String getNote() {
        return note;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
