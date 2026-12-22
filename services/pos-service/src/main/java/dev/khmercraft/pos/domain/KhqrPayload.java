package dev.khmercraft.pos.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A Bakong KHQR built locally (§20.10, port of the legacy {@code utils/khqr.ts}). KHQR is the National Bank
 * of Cambodia's EMVCo QR standard: a dynamic "individual" KHQR carries a Bakong account id, the amount and
 * the currency, so any Bakong banking app opens with the amount filled in and the money lands in that
 * account. Layout: {@code tag(2) + length(2) + value}, repeated, ending in a CRC-16 checksum.
 */
public final class KhqrPayload {

    /** A Bakong account id such as {@code sokdara@aba} (legacy validation). */
    public static final Pattern BAKONG_ACCOUNT = Pattern.compile("^[a-z0-9._-]{1,32}@[a-z0-9]{2,12}$", Pattern.CASE_INSENSITIVE);

    /** Shown to the payer, so the brand is Psara (ADR-0027). */
    private static final String FALLBACK_NAME = "Psara Seller";
    private static final String DEFAULT_CITY = "Phnom Penh";
    private static final Pattern NOT_PRINTABLE_ASCII = Pattern.compile("[^\\x20-\\x7E]");

    private KhqrPayload() {
    }

    /** USD only (D6); {@code billNumber} shows in the payer's app. */
    public record Request(
            String bakongAccountId, String merchantName, String merchantCity, BigDecimal amount, String billNumber,
            String storeLabel) {
    }

    public static String build(Request request, long createdAtMillis) {
        if (request.bakongAccountId() == null || !BAKONG_ACCOUNT.matcher(request.bakongAccountId()).matches()) {
            throw new IllegalArgumentException("Invalid Bakong account id");
        }
        String additional = (request.billNumber() == null ? "" : tlv("01", ascii(request.billNumber(), 25)))
                + (request.storeLabel() == null ? "" : tlv("03", ascii(request.storeLabel(), 25)));
        String body = tlv("00", "01")
                + tlv("01", "12")
                + tlv("29", tlv("00", request.bakongAccountId()))
                + tlv("52", "5999")
                + tlv("53", "840")
                + tlv("54", amount(request.amount()))
                + tlv("58", "KH")
                + tlv("59", ascii(request.merchantName(), 25))
                + tlv("60", ascii(request.merchantCity() == null ? DEFAULT_CITY : request.merchantCity(), 15))
                + (additional.isEmpty() ? "" : tlv("62", additional))
                + tlv("99", tlv("00", Long.toString(createdAtMillis)))
                + "6304";
        return body + crc16(body);
    }

    /** CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF), as EMVCo requires. */
    public static String crc16(String payload) {
        int crc = 0xFFFF;
        for (int i = 0; i < payload.length(); i++) {
            crc ^= payload.charAt(i) << 8;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 0x8000) != 0 ? (crc << 1 ^ 0x1021) & 0xFFFF : crc << 1 & 0xFFFF;
            }
        }
        return String.format(Locale.ROOT, "%04X", crc);
    }

    /** USD carries cents without trailing zeros, as JavaScript printed {@code Number(x.toFixed(2))}. */
    static String amount(BigDecimal amount) {
        BigDecimal cents = amount.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        return cents.scale() < 0 ? cents.setScale(0).toPlainString() : cents.toPlainString();
    }

    private static String tlv(String tag, String value) {
        return tag + String.format(Locale.ROOT, "%02d", value.length()) + value;
    }

    /** EMVCo fields are ASCII: strip accents and Khmer script, clamp to the field size. */
    private static String ascii(String value, int max) {
        String plain = value == null ? "" : NOT_PRINTABLE_ASCII.matcher(Normalizer.normalize(value, Normalizer.Form.NFKD))
                .replaceAll("").trim();
        String clamped = plain.length() > max ? plain.substring(0, max) : plain;
        return clamped.isEmpty() ? FALLBACK_NAME : clamped;
    }
}
