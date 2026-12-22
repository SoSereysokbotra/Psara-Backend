package dev.khmercraft.review.domain;

/** Review moderation states per spec §19.2 and §6.2 DDL. */
public enum ReviewModerationStatus {
    PENDING,
    APPROVED,
    REJECTED
}
