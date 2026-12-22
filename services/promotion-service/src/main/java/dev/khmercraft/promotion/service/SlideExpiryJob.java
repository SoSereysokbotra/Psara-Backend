package dev.khmercraft.promotion.service;

import dev.khmercraft.promotion.domain.PromotionSlide;
import dev.khmercraft.promotion.domain.SlideRules;
import dev.khmercraft.promotion.domain.SlideStatus;
import dev.khmercraft.promotion.repo.SlideRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * P10-T12: approved or paused slides whose window has ended become {@code EXPIRED} with
 * {@code slide.expired.v1} (Q-93). Each slide is re-checked under a row lock, so overlapping runs
 * on several replicas expire it once.
 */
@Component
public class SlideExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(SlideExpiryJob.class);

    private final SlideRepository slides;
    private final PromotionEvents events;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public SlideExpiryJob(SlideRepository slides, PromotionEvents events, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.slides = slides;
        this.events = events;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${khmercraft.promotion.expiry-interval-ms:300000}",
            initialDelayString = "${khmercraft.promotion.expiry-interval-ms:300000}")
    public void scheduled() {
        int expired = expireDue();
        if (expired > 0) {
            log.info("Expired {} promotion slides", expired);
        }
    }

    /** The number of slides this run expired; a second run right after changes nothing. */
    public int expireDue() {
        Instant now = clock.instant();
        List<UUID> due = slides.findExpiredIds(List.of(SlideStatus.APPROVED, SlideStatus.PAUSED), now);
        int count = 0;
        for (UUID id : due) {
            Boolean changed = transaction.execute(tx -> {
                PromotionSlide slide = slides.findByIdForUpdate(id).orElse(null);
                if (slide == null || !SlideRules.expires(slide.getStatus(), slide.getEndDate(), now)) {
                    return false;
                }
                slide.moveTo(SlideStatus.EXPIRED, now);
                events.expired(slide, now);
                return true;
            });
            if (Boolean.TRUE.equals(changed)) {
                count++;
            }
        }
        return count;
    }
}
