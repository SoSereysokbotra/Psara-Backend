package dev.khmercraft.admin.service;

import dev.khmercraft.admin.domain.AuditAddresses;
import dev.khmercraft.admin.repo.AuditLogRepository;
import dev.khmercraft.admin.repo.AuditLogRepository.AuditRow;
import dev.khmercraft.common.audit.AdminAction;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes one {@code admin_audit_log} row per {@code admin.action.performed.v1} (§21.5, Q-124). */
@Service
public class AuditTrail {

    private final AuditLogRepository rows;

    public AuditTrail(AuditLogRepository rows) {
        this.rows = rows;
    }

    /**
     * Runs in the consumer's de-duplication transaction. {@code json} writes {@code before}/{@code after} as JSON
     * text; an IP that is not an address literal is stored as null.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean record(UUID eventId, Instant occurredAt, String actorEmail, AdminAction action,
            Function<Object, String> json) {
        return rows.insert(new AuditRow(
                eventId,
                action.actorUserId(),
                actorEmail,
                action.action(),
                action.entityType(),
                action.entityId(),
                action.before() == null ? null : json.apply(action.before()),
                action.after() == null ? null : json.apply(action.after()),
                action.reason(),
                AuditAddresses.literalOrNull(action.ip()),
                action.userAgent(),
                occurredAt));
    }
}
