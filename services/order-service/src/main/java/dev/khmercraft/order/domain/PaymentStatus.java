package dev.khmercraft.order.domain;

/** Spec §19.2 canonical payment statuses. */
public enum PaymentStatus {
    PENDING,
    PAID,
    FAILED,
    REFUNDED
}
