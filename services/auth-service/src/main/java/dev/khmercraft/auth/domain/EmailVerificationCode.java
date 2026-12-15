package dev.khmercraft.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One issued email verification code; only the hash is stored (BR-54). */
@Entity
@Table(name = "email_verification_codes")
public class EmailVerificationCode {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected EmailVerificationCode() {
        // for JPA
    }

    private EmailVerificationCode(UUID id, UUID userId, String codeHash, Instant expiresAt) {
        this.id = id;
        this.userId = userId;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
        this.attempts = 0;
    }

    public static EmailVerificationCode issue(UUID id, UUID userId, String codeHash, Instant expiresAt) {
        return new EmailVerificationCode(id, userId, codeHash, expiresAt);
    }

    /** BR-54: a code is unusable after 10 minutes. */
    public boolean isExpiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }

    /** BR-54: after 5 attempts the code is burned and the client must request a new one (AUTH-10). */
    public boolean isExhausted() {
        return attempts >= VerificationCodes.MAX_ATTEMPTS;
    }

    public void recordFailedAttempt() {
        this.attempts++;
    }

    /**
     * A used code must not work again (BUG-010). Expiring the row keeps it the newest one, so an
     * older unexpired code cannot become current in its place.
     */
    public void consume(Instant now) {
        this.expiresAt = now;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getCodeHash() {
        return codeHash;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
