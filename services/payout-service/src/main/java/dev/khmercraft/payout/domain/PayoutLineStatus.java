package dev.khmercraft.payout.domain;

/** payout_lines.status (§21.1): ACTIVE lines hold the BR-24 guard; RELEASED lines free the order. */
public enum PayoutLineStatus {
    ACTIVE,
    RELEASED
}
