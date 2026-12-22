package dev.khmercraft.payout.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Outbox payloads published by {@code payout-service} (spec Appendix A, EVENT_AND_SAGA_DESIGN §8). */
public final class PayoutEvents {

    public static final String AGGREGATE = "payout";
    public static final String CREATED = "payout.created.v1";
    public static final String PAID = "payout.paid.v1";
    public static final String CANCELLED = "payout.cancelled.v1";

    private PayoutEvents() {
    }

    public record PayoutCreatedData(UUID payoutId, UUID storeId, BigDecimal amount, int lineCount) {
    }

    public record PayoutPaidData(UUID payoutId, UUID storeId, BigDecimal amount, String reference, Instant paidAt) {
    }

    public record PayoutCancelledData(UUID payoutId, UUID storeId, String reason) {
    }
}
