package dev.khmercraft.payment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A KHQR shown at a store's till (§5.12 {@code pos_khqr_transactions}, P11). {@code BAKONG} pays the
 * store's own account, so only the cashier can confirm it; {@code PAYWAY} is confirmed by PayWay.
 */
@Entity
@Table(name = "pos_khqr_transactions")
public class PosKhqrTransaction {

    public static final String PENDING = "PENDING";
    public static final String PAID = "PAID";
    public static final String EXPIRED = "EXPIRED";

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "tran_id", nullable = false, length = 40)
    private String tranId;

    @Column(nullable = false, length = 10)
    private String mode;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "qr_string", columnDefinition = "text")
    private String qrString;

    @Column(columnDefinition = "text")
    private String deeplink;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "confirmed_by", length = 20)
    private String confirmedBy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_payload", columnDefinition = "jsonb")
    private String rawPayload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PosKhqrTransaction() {
    }

    public PosKhqrTransaction(UUID id, UUID storeId, String tranId, String mode, BigDecimal amount, String qrString,
            String deeplink, Instant expiresAt, String rawPayload, Instant now) {
        this.id = id;
        this.storeId = storeId;
        this.tranId = tranId;
        this.mode = mode;
        this.amount = amount;
        this.currency = "USD";
        this.status = PENDING;
        this.qrString = qrString;
        this.deeplink = deeplink;
        this.expiresAt = expiresAt;
        this.rawPayload = rawPayload;
        this.createdAt = now;
    }

    public boolean isPending() {
        return PENDING.equals(status);
    }

    public void paid(String by, Instant now, String raw) {
        this.status = PAID;
        this.paidAt = now;
        this.confirmedBy = by;
        if (raw != null) {
            this.rawPayload = raw;
        }
    }

    public void expired() {
        this.status = EXPIRED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getTranId() {
        return tranId;
    }

    public String getMode() {
        return mode;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getStatus() {
        return status;
    }

    public String getQrString() {
        return qrString;
    }

    public String getDeeplink() {
        return deeplink;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getPaidAt() {
        return paidAt;
    }

    public String getConfirmedBy() {
        return confirmedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
