package dev.khmercraft.order.domain;

/** Spec §19.2 canonical actors for order status transitions. */
public enum StatusActor {
    BUYER,
    SELLER,
    ADMIN,
    SYSTEM
}
