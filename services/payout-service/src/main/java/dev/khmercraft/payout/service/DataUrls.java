package dev.khmercraft.payout.service;

import java.util.regex.Pattern;

/** Upload rules carried over from the legacy validation (payouts.validation.ts). */
final class DataUrls {

    static final int MAX_LENGTH = 5_000_000;
    private static final Pattern IMAGE = Pattern.compile("^data:image/(png|jpe?g|webp);base64,", Pattern.CASE_INSENSITIVE);
    private static final Pattern RECEIPT =
            Pattern.compile("^data:(image/(png|jpe?g|webp)|application/pdf);base64,", Pattern.CASE_INSENSITIVE);

    private DataUrls() {
    }

    static boolean isImage(String value) {
        return value != null && value.length() <= MAX_LENGTH && IMAGE.matcher(value).find();
    }

    static boolean isReceipt(String value) {
        return value != null && value.length() <= MAX_LENGTH && RECEIPT.matcher(value).find();
    }

    static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
