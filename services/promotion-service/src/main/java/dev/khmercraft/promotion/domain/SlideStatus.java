package dev.khmercraft.promotion.domain;

/** §19.2 SlideStatus; transitions are guarded by {@link SlideRules}. */
public enum SlideStatus {
    DRAFT, PENDING_APPROVAL, APPROVED, PAUSED, REJECTED, EXPIRED
}
