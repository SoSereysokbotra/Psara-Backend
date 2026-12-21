package dev.khmercraft.order.domain;

/** Spec §19.2 canonical payment methods. */
public enum PaymentMethod {
    COD,
    ABA_PAYWAY,
    ABA_DEMO,
    STRIPE_SANDBOX,
    POS_CASH,
    POS_KHQR;

    /** BR-14: COD and ABA_PAYWAY start PENDING; every other method starts PAID. */
    public PaymentStatus initialPaymentStatus() {
        return (this == COD || this == ABA_PAYWAY) ? PaymentStatus.PENDING : PaymentStatus.PAID;
    }
}
