package dev.khmercraft.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One previous password hash of a user (table {@code password_history}, V3, Q-47). Written when a
 * password is replaced; the current hash lives in {@code users.password_hash}.
 */
@Entity
@Table(name = "password_history")
public class PasswordHistoryEntry {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PasswordHistoryEntry() {
        // for JPA
    }

    private PasswordHistoryEntry(UUID id, UUID userId, String passwordHash, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
    }

    public static PasswordHistoryEntry of(UUID id, UUID userId, String passwordHash, Instant createdAt) {
        return new PasswordHistoryEntry(id, userId, passwordHash, createdAt);
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
