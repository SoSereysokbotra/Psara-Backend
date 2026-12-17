package dev.khmercraft.store.shadow;

/** Every way in which store-service may answer differently from the legacy API, and the rule that says so. */
enum AcceptedDifference {
    ORDER_OF_EQUAL_ROWS("Sellers with an equal sold count may come in another order"),
    ACCOUNT_STATUS("A seller whose account is suspended or gone is still listed (Q-68)"),
    UNKNOWN_STORE("Collections of a store that is unknown or not open are 404 STORE_NOT_FOUND (Q-70)"),
    UNPUBLISHED_HIDDEN("A collection leaves out products that are not published (CAT-9, Q-69)"),
    COLLECTION_PHOTO("A collection product shows its main photo; the legacy API only looked at the gallery (Q-69)"),
    PUBLIC_NAME("The text on a verified store says Psara instead of KhmerCraft (ADR-0027)");

    private final String reason;

    AcceptedDifference(String reason) {
        this.reason = reason;
    }

    String reason() {
        return reason;
    }
}
