package dev.khmercraft.support.domain;

/** §19.3 {@code SupportStatus}. Moves between statuses are decided by {@link SupportStatusPolicy}. */
public enum SupportStatus {
    DRAFT, OPEN, IN_PROGRESS, WAITING_FOR_SELLER, RESOLVED, CLOSED
}
