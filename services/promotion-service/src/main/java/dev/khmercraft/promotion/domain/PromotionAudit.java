package dev.khmercraft.promotion.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One row per admin promotion decision: campaign and slide changes, reviews, reorders (§21.5, Q-91). */
@Entity
@Table(name = "promotion_audit")
public class PromotionAudit {

    @Id
    private UUID id;

    @Column(name = "actor_id", nullable = false)
    private UUID actorId;

    @Column(nullable = false, length = 40)
    private String action;

    @Column(name = "target_id")
    private UUID targetId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PromotionAudit() {
    }

    public PromotionAudit(UUID id, UUID actorId, String action, UUID targetId, Map<String, Object> detail, Instant now) {
        this.id = id;
        this.actorId = actorId;
        this.action = action;
        this.targetId = targetId;
        this.detail = Map.copyOf(detail);
        this.createdAt = now;
    }
}
