package dev.khmercraft.payout.domain;

/** payable_ledger states (§6.2). Availability is derived from available_at, so AVAILABLE is never stored (P9-T6). */
public enum LedgerStatus {
    PENDING,
    AVAILABLE,
    IN_PAYOUT,
    PAID,
    REVERSED
}
