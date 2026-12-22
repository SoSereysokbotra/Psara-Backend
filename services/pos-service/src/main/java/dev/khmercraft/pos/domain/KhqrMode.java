package dev.khmercraft.pos.domain;

/** Where a POS KHQR pays: the store's own Bakong account, or PayWay when none is set (§20.10). */
public enum KhqrMode {
    BAKONG, PAYWAY
}
