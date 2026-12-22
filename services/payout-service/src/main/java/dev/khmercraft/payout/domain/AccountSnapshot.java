package dev.khmercraft.payout.domain;

/** BR-28: the payout account as it was when the payout was created; later edits never change it. */
public record AccountSnapshot(String method, String bankName, String accountName, String accountNumber) {
}
