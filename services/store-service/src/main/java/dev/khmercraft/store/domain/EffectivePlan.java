package dev.khmercraft.store.domain;

import java.time.Instant;

/**
 * The plan a store is entitled to now (BR-31). A paid plan ends at its expiry date by being read
 * differently, so no stored value and no scheduled job is involved.
 */
public final class EffectivePlan {

    private EffectivePlan() {
    }

    public static SubscriptionPlan of(SubscriptionPlan bought, Instant expiresAt, Instant now) {
        boolean running = expiresAt != null && expiresAt.isAfter(now);
        return running ? bought : SubscriptionPlan.STARTER;
    }
}
