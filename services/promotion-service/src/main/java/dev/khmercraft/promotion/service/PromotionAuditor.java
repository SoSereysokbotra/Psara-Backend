package dev.khmercraft.promotion.service;

import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.promotion.domain.PromotionAudit;
import dev.khmercraft.promotion.repo.PromotionAuditRepository;
import dev.khmercraft.security.web.RequestOrigins;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Append-only record of admin promotion decisions (§21.5 audit rule, Q-91). Runs in the caller's transaction: it
 * writes the local {@code promotion_audit} row and appends {@code admin.action.performed.v1}, which admin-service
 * stores in {@code admin_audit_log} (Q-124). A detail with {@code from}/{@code to} keys is split into before and
 * after; any other detail is the {@code after} value. A {@code reason} key is also the row's reason.
 */
@Component
public class PromotionAuditor {

    private static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private final PromotionAuditRepository audits;
    private final Outbox outbox;
    private final IdGenerator ids;
    private final Clock clock;

    public PromotionAuditor(PromotionAuditRepository audits, Outbox outbox, IdGenerator ids, Clock clock) {
        this.audits = audits;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
    }

    public void record(UUID actorId, String action, UUID targetId, Map<String, Object> detail) {
        audits.save(new PromotionAudit(ids.nextId(), actorId, action, targetId, detail, clock.instant()));
        boolean split = detail.containsKey("from") && detail.containsKey("to");
        outbox.append(OutboxMessage.of("admin-action", actorId, ADMIN_ACTION_PERFORMED, AdminAction.of(
                actorId,
                action,
                entityType(action),
                targetId,
                split ? Map.of("status", detail.get("from")) : null,
                split ? Map.of("status", detail.get("to")) : detail,
                detail.get("reason") instanceof String reason ? reason : null,
                RequestOrigins.current())));
    }

    static String entityType(String action) {
        if (action.startsWith("CAMPAIGN_")) {
            return "campaign";
        }
        if (action.equals("SLIDES_REORDERED")) {
            return "slide-placement";
        }
        return "slide";
    }
}
