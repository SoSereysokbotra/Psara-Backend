package dev.khmercraft.payout.service;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.payout.domain.PayoutAudit;
import dev.khmercraft.payout.repo.PayoutAuditRepository;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Append-only record of admin money decisions (P9-T11 audit hook, Q-77). Runs in the caller's transaction. */
@Component
public class PayoutAuditor {

    private final PayoutAuditRepository audits;
    private final IdGenerator ids;
    private final Clock clock;

    public PayoutAuditor(PayoutAuditRepository audits, IdGenerator ids, Clock clock) {
        this.audits = audits;
        this.ids = ids;
        this.clock = clock;
    }

    public void record(UUID actorId, String action, UUID targetId, Map<String, Object> detail) {
        audits.save(new PayoutAudit(ids.nextId(), actorId, action, targetId, detail, clock.instant()));
    }
}
