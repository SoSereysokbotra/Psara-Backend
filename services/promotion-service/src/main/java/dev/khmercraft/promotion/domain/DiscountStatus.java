package dev.khmercraft.promotion.domain;

import java.time.Instant;

/** §19.2 DiscountStatus. The status a seller sees is computed when read, not stored (§20.9). */
public enum DiscountStatus {
    DRAFT, ACTIVE, SCHEDULED, EXPIRED;

    /** {@code EXPIRED} once {@code endDate < now}, {@code SCHEDULED} before {@code startDate}, else {@code ACTIVE}. */
    public static DiscountStatus at(Instant startDate, Instant endDate, Instant now) {
        if (endDate.isBefore(now)) {
            return EXPIRED;
        }
        if (startDate.isAfter(now)) {
            return SCHEDULED;
        }
        return ACTIVE;
    }
}
