package dev.khmercraft.payout.service;

import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.payout.domain.PayoutAudit;
import dev.khmercraft.payout.repo.PayoutAuditRepository;
import dev.khmercraft.security.web.RequestOrigins;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Append-only record of admin money decisions (P9-T11 audit hook, Q-77). Runs in the caller's transaction: it writes
 * the local {@code payout_audit} row and appends {@code admin.action.performed.v1}, which admin-service stores in
 * {@code admin_audit_log} (§21.5, Q-124). A detail with {@code before}/{@code after} keys is split into those columns;
 * any other detail is the {@code after} value. A {@code reason} key is also the row's reason.
 */
@Component
public class PayoutAuditor {

    private static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private final PayoutAuditRepository audits;
    private final Outbox outbox;
    private final IdGenerator ids;
    private final Clock clock;

    public PayoutAuditor(PayoutAuditRepository audits, Outbox outbox, IdGenerator ids, Clock clock) {
        this.audits = audits;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
    }

    public void record(UUID actorId, String action, UUID targetId, Map<String, Object> detail) {
        audits.save(new PayoutAudit(ids.nextId(), actorId, action, targetId, detail, clock.instant()));
        boolean split = detail.containsKey("before") || detail.containsKey("after");
        outbox.append(OutboxMessage.of("admin-action", actorId, ADMIN_ACTION_PERFORMED, AdminAction.of(
                actorId,
                action,
                entityType(action),
                targetId,
                split ? detail.get("before") : null,
                split ? detail.get("after") : detail,
                detail.get("reason") instanceof String reason ? reason : null,
                RequestOrigins.current())));
    }

    static String entityType(String action) {
        if (action.startsWith("SETTINGS_")) {
            return "payout-settings";
        }
        if (action.startsWith("ACCOUNT_")) {
            return "payout-account";
        }
        return "payout";
    }
}
