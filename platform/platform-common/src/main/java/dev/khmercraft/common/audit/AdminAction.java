package dev.khmercraft.common.audit;

import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code admin.action.performed.v1}: one admin mutation, appended to the owning service's outbox in the
 * same transaction as the change and stored by admin-service as one {@code admin_audit_log} row (§21.5, Q-124).
 *
 * <p>Text is cut to the column sizes of §21.5 so the row always fits: {@code action} 80, {@code entityType} 60,
 * {@code entityId} 64, {@code reason} 500; {@code userAgent} is kept to 512 characters. {@code before} and
 * {@code after} are plain JSON-serialisable values (maps of scalars); never put secrets or full account numbers in
 * them (SECURITY_ARCHITECTURE §10).
 */
public record AdminAction(
        UUID actorUserId,
        String action,
        String entityType,
        String entityId,
        Object before,
        Object after,
        String reason,
        String ip,
        String userAgent) {

    static final int ACTION_MAX = 80;
    static final int ENTITY_TYPE_MAX = 60;
    static final int ENTITY_ID_MAX = 64;
    static final int REASON_MAX = 500;
    static final int USER_AGENT_MAX = 512;
    static final int IP_MAX = 64;

    public AdminAction {
        Objects.requireNonNull(actorUserId, "actorUserId must not be null");
        action = required(action, "action", ACTION_MAX);
        entityType = required(entityType, "entityType", ENTITY_TYPE_MAX);
        entityId = optional(entityId, ENTITY_ID_MAX);
        reason = optional(reason, REASON_MAX);
        ip = optional(ip, IP_MAX);
        userAgent = optional(userAgent, USER_AGENT_MAX);
    }

    /**
     * An action on one entity; {@code entityId} may be {@code null} for a platform-wide change (settings, prices).
     */
    public static AdminAction of(
            UUID actorUserId,
            String action,
            String entityType,
            Object entityId,
            Object before,
            Object after,
            String reason,
            RequestOrigin origin) {
        RequestOrigin from = origin == null ? RequestOrigin.NONE : origin;
        return new AdminAction(actorUserId, action, entityType, entityId == null ? null : entityId.toString(),
                before, after, reason, from.ip(), from.userAgent());
    }

    private static String required(String value, String field, int max) {
        String trimmed = optional(value, max);
        if (trimmed == null) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return trimmed;
    }

    private static String optional(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
