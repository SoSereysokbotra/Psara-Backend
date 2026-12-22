package dev.khmercraft.support.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One message of a case thread (§6.2 {@code support_messages}); the first is the case description. */
@Entity
@Table(name = "support_messages")
public class SupportMessage {

    @Id
    private UUID id;

    @Column(name = "case_id", nullable = false)
    private UUID caseId;

    @Column(name = "sender_user_id")
    private UUID senderUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "sender_role", nullable = false, length = 20)
    private SenderRole senderRole;

    @Column(name = "sender_name", nullable = false, length = 160)
    private String senderName;

    @Column(nullable = false)
    private String text;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected SupportMessage() {
    }

    public SupportMessage(
            UUID id, UUID caseId, UUID senderUserId, SenderRole senderRole, String senderName, String text, Instant createdAt) {
        this.id = id;
        this.caseId = caseId;
        this.senderUserId = senderUserId;
        this.senderRole = senderRole;
        this.senderName = senderName;
        this.text = text;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCaseId() {
        return caseId;
    }

    public UUID getSenderUserId() {
        return senderUserId;
    }

    public SenderRole getSenderRole() {
        return senderRole;
    }

    public String getSenderName() {
        return senderName;
    }

    public String getText() {
        return text;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
