package dev.khmercraft.common.domain;

/** Stable API error codes and their documented HTTP status. */
public enum ErrorCode {
    INVALID_CODE(400),
    INVALID_RESET_TOKEN(400),
    CART_EMPTY(400),
    CANNOT_EDIT(400),
    SHIFT_ALREADY_OPEN(400),
    PAYMENT_REQUIRED(400),
    ALREADY_PAID(400),
    SIGNATURE_INVALID(400),
    /** Promotions (§20.9, P10): submitting a slide without a title; legacy code. */
    MISSING_TITLE(400),
    /** Change-password with a wrong current password (spec §20.1); added by P1-T9. */
    WRONG_PASSWORD(400),
    /** POS (§20.10, P11, legacy codes): a cash movement, KHQR or tender amount that cannot be used. */
    INVALID_AMOUNT(400),
    /** POS (P11, legacy codes): refunding a voided sale, voiding a refunded one, returning more than was sold. */
    ORDER_VOIDED(400),
    ORDER_REFUNDED(400),
    REFUND_LIMIT_EXCEEDED(400),
    INVALID_CREDENTIALS(401),
    INVALID_REFRESH_TOKEN(401),
    TOKEN_STALE(401),
    ACCOUNT_INACTIVE(403),
    EMAIL_NOT_VERIFIED(403),
    /** Authenticated but wrong role (C-3). Not in spec §19.5; added by P0-T5, see open-questions Q-28. */
    FORBIDDEN(403),
    ORDER_NOT_FOUND(404),
    STORE_NOT_FOUND(404),
    PRODUCT_NOT_FOUND(404),
    IMAGE_NOT_FOUND(404),
    /** A collection that is unknown, hidden or from another store (§20.8): the code of the legacy API. */
    COLLECTION_NOT_FOUND(404),
    CART_ITEM_NOT_FOUND(404),
    ORDER_ITEM_NOT_FOUND(404),
    /** Address book, owner-scoped: a foreign or missing address is 404 (spec §20.16, A-7). */
    ADDRESS_NOT_FOUND(404),
    /** Admin user management: an unknown user id is 404 (spec §20.13, P1-T14). */
    USER_NOT_FOUND(404),
    APPLICATION_NOT_FOUND(404),
    CATEGORY_NOT_FOUND(404),
    WAREHOUSE_NOT_FOUND(404),
    REVIEW_NOT_FOUND(404),
    /** Payouts (§20.12, P9): an unknown or foreign payout; legacy code. */
    PAYOUT_NOT_FOUND(404),
    /** Generic legacy 404 used by the payout account review (§20.12, P9). */
    NOT_FOUND(404),
    INSUFFICIENT_STOCK(409),
    OUT_OF_STOCK(409),
    ILLEGAL_TRANSITION(409),
    ALREADY_IN_STATUS(409),
    ALREADY_APPLIED(409),
    ALREADY_REVIEWED(409),
    ORDER_NOT_DELIVERED(409),
    PRODUCT_IN_OPEN_ORDERS(409),
    SLUG_TAKEN(409),
    EMAIL_IN_USE(409),
    ALREADY_REPLIED(409),
    ORDER_NOT_PAYABLE(409),
    CASE_CLOSED(409),
    MEDIA_IN_USE(409),
    UPLOAD_NOT_FOUND(409),
    ADDRESS_LIMIT(409),
    /** Payout creation and run-due (P9, legacy codes): see open-questions Q-78. */
    NO_PAYOUT_ACCOUNT(409),
    PAYOUT_ACCOUNT_UNVERIFIED(409),
    PAYOUT_IN_PROGRESS(409),
    NOTHING_TO_PAY(409),
    PAYOUT_NOT_PENDING(409),
    /** Promotions (P10, legacy codes): reviewing a seller's draft, an admin status change the table forbids. */
    SLIDE_NOT_SUBMITTED(409),
    INVALID_SLIDE_TRANSITION(409),
    /** Promotions (P10): paying for a slide that is not approved; see open-questions Q-88. */
    SLIDE_NOT_PAYABLE(409),
    /** Promotions (P10): a store's discount codes are unique, case-insensitively (§21.8); see Q-96. */
    DISCOUNT_CODE_TAKEN(409),
    /** POS (P11): a second refund of one sale (§21.4 partial unique index, POS-5); see Q-104. */
    ALREADY_REFUNDED(409),
    /** POS (P11): a void §21.4 does not allow (a paid KHQR sale, or a cash sale of a closed shift); see Q-104. */
    VOID_NOT_ALLOWED(409),
    /** POS (P11): register numbers are unique in a store (POS-10); see Q-101. */
    REGISTER_NUMBER_TAKEN(409),
    /** POS (P11): a product that is no longer for sale (archived or draft) in a POS sale; see Q-102. */
    PRODUCT_UNAVAILABLE(409),
    /** POS (P11): a KHQR transaction that expired before it was paid; see Q-103. */
    KHQR_EXPIRED(409),
    /** POS (§20.10, legacy code and status): no Bakong account and no PayWay to fall back on. */
    KHQR_NOT_SET_UP(409),
    FILE_TOO_LARGE(413),
    UNSUPPORTED_MEDIA_TYPE(415),
    VALIDATION_ERROR(422),
    INVALID_SORT_FIELD(400),
    ACCOUNT_LOCKED(423),
    RATE_LIMITED(429),
    INTERNAL_ERROR(500),
    PAYWAY_REQUEST_FAILED(502),
    PAYMENT_UNAVAILABLE(503),
    EMAIL_NOT_CONFIGURED(503),
    OAUTH_NOT_CONFIGURED(503),
    /** The gateway could not get an answer from the service behind it. Not in spec §19.5; see Q-61. */
    UPSTREAM_UNAVAILABLE(503);

    private final int httpStatus;

    ErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String code() {
        return name();
    }
}
