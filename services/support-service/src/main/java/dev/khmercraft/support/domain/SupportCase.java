package dev.khmercraft.support.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * A support case (§6.2 {@code support_cases} with the §21.1 columns). Every case belongs to a store: a seller
 * opens one for their store, a buyer opens one about a store (Q-108). The service checks status moves with
 * {@link SupportStatusPolicy} before calling {@link #moveTo} or {@link #replied}.
 */
@Entity
@Table(name = "support_cases")
public class SupportCase {

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "seller_user_id", nullable = false)
    private UUID sellerUserId;

    @Column(name = "buyer_user_id")
    private UUID buyerUserId;

    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "case_number", nullable = false, length = 40)
    private String caseNumber;

    @Column(nullable = false, length = 200)
    private String subject;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SupportCategory category;

    @Column(nullable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SupportPriority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SupportStatus status;

    private String resolution;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SupportCase() {
    }

    /** What a new case says; the opener's role decides whether it is a buyer case. */
    public record Opening(
            UUID storeId, UUID sellerUserId, UUID buyerUserId, UUID orderId, String subject, SupportCategory category,
            String description, SupportPriority priority) {
    }

    /** A new case is OPEN, as the legacy API created it. */
    public static SupportCase open(UUID id, String caseNumber, Opening opening, Instant now) {
        SupportCase opened = new SupportCase();
        opened.id = id;
        opened.caseNumber = caseNumber;
        opened.storeId = opening.storeId();
        opened.sellerUserId = opening.sellerUserId();
        opened.buyerUserId = opening.buyerUserId();
        opened.orderId = opening.orderId();
        opened.subject = opening.subject();
        opened.category = opening.category();
        opened.description = opening.description();
        opened.priority = opening.priority();
        opened.status = SupportStatus.OPEN;
        opened.createdAt = now;
        opened.updatedAt = now;
        return opened;
    }

    /** A reply was added: the case moves to the status the writer's role implies (§5.11). */
    public void replied(SenderRole writer, Instant now) {
        if (status == SupportStatus.RESOLVED) {
            clearResolution();
        }
        status = SupportStatusPolicy.afterReply(writer);
        updatedAt = now;
    }

    /**
     * An admin's status change, already allowed by {@link SupportStatusPolicy#change}. Settling a case
     * (RESOLVED, CLOSED) records who and when, and the resolution when one is given; closing a resolved case
     * keeps its resolution. Reopening clears it.
     */
    public void moveTo(SupportStatus next, String newResolution, UUID by, Instant now) {
        if (SupportStatusPolicy.isSettled(next)) {
            if (newResolution != null) {
                resolution = newResolution;
            }
            if (!SupportStatusPolicy.isSettled(status)) {
                resolvedAt = now;
                resolvedBy = by;
            }
        } else {
            clearResolution();
        }
        status = next;
        updatedAt = now;
    }

    private void clearResolution() {
        resolution = null;
        resolvedAt = null;
        resolvedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSellerUserId() {
        return sellerUserId;
    }

    public UUID getBuyerUserId() {
        return buyerUserId;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public String getCaseNumber() {
        return caseNumber;
    }

    public String getSubject() {
        return subject;
    }

    public SupportCategory getCategory() {
        return category;
    }

    public String getDescription() {
        return description;
    }

    public SupportPriority getPriority() {
        return priority;
    }

    public SupportStatus getStatus() {
        return status;
    }

    public String getResolution() {
        return resolution;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public UUID getResolvedBy() {
        return resolvedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
