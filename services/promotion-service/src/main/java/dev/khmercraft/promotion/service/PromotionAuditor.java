package dev.khmercraft.promotion.service;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.promotion.domain.PromotionAudit;
import dev.khmercraft.promotion.repo.PromotionAuditRepository;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Append-only record of admin promotion decisions (§21.5 audit rule, Q-91). Runs in the caller's transaction. */
@Component
public class PromotionAuditor {

    private final PromotionAuditRepository audits;
    private final IdGenerator ids;
    private final Clock clock;

    public PromotionAuditor(PromotionAuditRepository audits, IdGenerator ids, Clock clock) {
        this.audits = audits;
        this.ids = ids;
        this.clock = clock;
    }

    public void record(UUID actorId, String action, UUID targetId, Map<String, Object> detail) {
        audits.save(new PromotionAudit(ids.nextId(), actorId, action, targetId, detail, clock.instant()));
    }
}
