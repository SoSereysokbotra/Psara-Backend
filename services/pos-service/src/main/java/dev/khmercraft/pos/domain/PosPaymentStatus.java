package dev.khmercraft.pos.domain;

/** A KHQR sale is {@code PENDING} until its payment is confirmed (POS-4, Q-103); a cash sale is paid at once. */
public enum PosPaymentStatus {
    PENDING, PAID
}
