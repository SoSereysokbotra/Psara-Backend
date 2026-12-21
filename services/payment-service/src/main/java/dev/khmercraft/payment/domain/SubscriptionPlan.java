package dev.khmercraft.payment.domain;

/** Canonical subscription plans with BR-30 display labels. */
public enum SubscriptionPlan {
    STARTER("Starter"),
    STANDARD("Growth"),
    PREMIUM("Professional");

    private final String label;

    SubscriptionPlan(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
