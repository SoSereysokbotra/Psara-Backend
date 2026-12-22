package dev.khmercraft.notification.domain;

import java.util.Objects;
import java.util.UUID;

/** Who a notification is for: a user named by the event, or the owner of a store, looked up when unknown. */
public record Recipient(Kind kind, UUID ref) {

    public enum Kind { USER, STORE_OWNER }

    public Recipient {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(ref, "ref");
    }

    public static Recipient user(UUID userId) {
        return new Recipient(Kind.USER, userId);
    }

    public static Recipient storeOwner(UUID storeId) {
        return new Recipient(Kind.STORE_OWNER, storeId);
    }
}
