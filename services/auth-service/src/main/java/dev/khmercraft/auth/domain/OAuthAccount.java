package dev.khmercraft.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One provider identity linked to a local account (spec §6.2 {@code oauth_accounts}, §8.4). The
 * unique key {@code (provider, subject)} is what makes a repeated callback idempotent.
 */
@Entity
@Table(name = "oauth_accounts")
public class OAuthAccount {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 20)
    private String provider;

    @Column(nullable = false, length = 255)
    private String subject;

    @Column(length = 255)
    private String email;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OAuthAccount() {
        // for JPA
    }

    private OAuthAccount(UUID id, UUID userId, String provider, String subject, String email) {
        this.id = id;
        this.userId = userId;
        this.provider = provider;
        this.subject = subject;
        this.email = email;
    }

    public static OAuthAccount create(
            UUID id, UUID userId, String provider, String subject, String email) {
        return new OAuthAccount(id, userId, provider, subject, email);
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

    public String getProvider() {
        return provider;
    }

    public String getSubject() {
        return subject;
    }

    public String getEmail() {
        return email;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
