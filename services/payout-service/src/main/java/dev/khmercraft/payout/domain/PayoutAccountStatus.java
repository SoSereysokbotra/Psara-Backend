package dev.khmercraft.payout.domain;

/** Payout account verification states (§6.2). */
public enum PayoutAccountStatus {
    PENDING_VERIFICATION,
    VERIFIED,
    REJECTED
}
