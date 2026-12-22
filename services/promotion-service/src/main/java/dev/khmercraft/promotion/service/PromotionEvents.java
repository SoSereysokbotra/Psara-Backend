package dev.khmercraft.promotion.service;

import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.promotion.domain.PromotionSlide;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Slide events through the outbox, in the caller's transaction (A-14; spec Appendix A,
 * EVENT_AND_SAGA_DESIGN §9). Each idempotency key names the slide and the decision, so a retried
 * write never publishes twice.
 */
@Component
public class PromotionEvents {

    public static final String AGGREGATE = "slide";
    public static final String SUBMITTED = "slide.submitted.v1";
    public static final String APPROVED = "slide.approved.v1";
    public static final String REJECTED = "slide.rejected.v1";
    public static final String EXPIRED = "slide.expired.v1";

    private final Outbox outbox;

    public PromotionEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    public record SlideSubmittedData(UUID slideId, UUID storeId, String title) {
    }

    public record SlideApprovedData(UUID slideId, UUID storeId, Instant startDate, Instant endDate, BigDecimal totalPrice) {
    }

    public record SlideRejectedData(UUID slideId, UUID storeId, String reason) {
    }

    public record SlideExpiredData(UUID slideId, UUID storeId, Instant endDate) {
    }

    void submitted(PromotionSlide slide, Instant at) {
        append(slide, SUBMITTED, new SlideSubmittedData(slide.getId(), slide.getStoreId(), slide.getTitle()), at);
    }

    void approved(PromotionSlide slide, Instant at) {
        append(slide, APPROVED, new SlideApprovedData(slide.getId(), slide.getStoreId(), slide.getStartDate(),
                slide.getEndDate(), slide.getTotalPrice()), at);
    }

    void rejected(PromotionSlide slide, Instant at) {
        append(slide, REJECTED, new SlideRejectedData(slide.getId(), slide.getStoreId(), slide.getRejectionReason()), at);
    }

    void expired(PromotionSlide slide, Instant at) {
        append(slide, EXPIRED, new SlideExpiredData(slide.getId(), slide.getStoreId(), slide.getEndDate()), at);
    }

    private void append(PromotionSlide slide, String type, Object data, Instant at) {
        outbox.append(new OutboxMessage(AGGREGATE, slide.getId(), type, data,
                "slide:" + slide.getId() + ":" + type + ":" + at.toEpochMilli()));
    }
}
