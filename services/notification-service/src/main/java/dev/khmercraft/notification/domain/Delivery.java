package dev.khmercraft.notification.domain;

/** Which channels a user accepts for one notification category (Q-115). Without a stored preference, both. */
public record Delivery(boolean email, boolean inApp) {

    public static final Delivery ALL = new Delivery(true, true);
}
