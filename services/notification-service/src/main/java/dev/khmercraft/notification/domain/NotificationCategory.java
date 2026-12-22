package dev.khmercraft.notification.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The family an event type belongs to, by the part before its first dot. It is the legacy seller feed's card type
 * and icon (Q-116) and the {@code type} a user sets notification preferences for (Q-115). {@code SYSTEM} catches
 * anything else and cannot be chosen: no rule notifies with it.
 */
public enum NotificationCategory {
    ORDER("cart"), ADVERTISEMENT("sparkles"), FINANCE("wallet"), SUPPORT("help"), REVIEW("star"), STORE("store"),
    SYSTEM("bell");

    /** The categories a preference can name, in the order they are listed. */
    public static final List<NotificationCategory> CHOOSABLE =
            Arrays.stream(values()).filter(category -> category != SYSTEM).toList();

    private final String icon;

    NotificationCategory(String icon) {
        this.icon = icon;
    }

    public String icon() {
        return icon;
    }

    public static NotificationCategory of(String eventType) {
        String family = eventType == null ? "" : eventType.substring(0, Math.max(eventType.indexOf('.'), 0));
        return switch (family) {
            case "order", "payment" -> ORDER;
            case "slide" -> ADVERTISEMENT;
            case "payout", "subscription" -> FINANCE;
            case "support" -> SUPPORT;
            case "review" -> REVIEW;
            case "store" -> STORE;
            default -> SYSTEM;
        };
    }

    /** A choosable category by its exact name; empty for anything else, {@code SYSTEM} included. */
    public static Optional<NotificationCategory> choosable(String name) {
        return CHOOSABLE.stream().filter(category -> category.name().equals(name)).findFirst();
    }
}
