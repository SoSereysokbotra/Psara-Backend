package dev.khmercraft.payment.payway;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure ABA PayWay HMAC-SHA512 signer and verifier (spec §19.7).
 * Never logs or exposes API keys or computed signatures.
 */
public final class PaywaySigner {

    private static final String HMAC_SHA512 = "HmacSHA512";

    /** Exact §19.7 field order for multipart purchase hash calculation. */
    public static final List<String> PURCHASE_FIELD_ORDER = List.of(
            "req_time",
            "merchant_id",
            "tran_id",
            "amount",
            "items",
            "shipping",
            "firstname",
            "lastname",
            "email",
            "phone",
            "type",
            "payment_option",
            "return_url",
            "cancel_url",
            "continue_success_url",
            "return_deeplink",
            "currency",
            "custom_fields",
            "return_params",
            "payout",
            "lifetime",
            "additional_params",
            "google_pay_token",
            "skip_success_page");

    private PaywaySigner() {
    }

    public static String signPurchase(Map<String, String> fields, String apiKey) {
        StringBuilder b2sign = new StringBuilder();
        for (String key : PURCHASE_FIELD_ORDER) {
            String value = fields.get(key);
            if (value != null) {
                b2sign.append(value);
            }
        }
        return hmacSha512Base64(b2sign.toString(), apiKey);
    }

    public static String signCheckTransaction(String reqTime, String merchantId, String tranId, String apiKey) {
        String payload = nonNull(reqTime) + nonNull(merchantId) + nonNull(tranId);
        return hmacSha512Base64(payload, apiKey);
    }

    /**
     * What ABA signs in the {@code X-PayWay-HMAC-SHA512} header of a callback: every value of the body in the
     * alphabetical order of its key, without {@code hash}. ABA does not document it (Q-136).
     */
    public static String callbackPayload(Map<String, Object> body) {
        StringBuilder payload = new StringBuilder();
        new TreeMap<>(body).forEach((key, value) -> {
            if (!"hash".equals(key)) {
                payload.append(text(value));
            }
        });
        return payload.toString();
    }

    private static String text(Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
        }
        return value instanceof String || value instanceof Boolean ? value.toString() : "";
    }

    public static boolean verifyHmac(String payload, String providedSignature, String apiKey) {
        if (providedSignature == null || providedSignature.isBlank() || apiKey == null || apiKey.isBlank()) {
            return false;
        }
        String expected = hmacSha512Base64(nonNull(payload), apiKey);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                providedSignature.trim().getBytes(StandardCharsets.UTF_8));
    }

    public static String hmacSha512Base64(String data, String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("PayWay API key must not be blank");
        }
        try {
            Mac mac = Mac.getInstance(HMAC_SHA512);
            mac.init(new SecretKeySpec(apiKey.getBytes(StandardCharsets.UTF_8), HMAC_SHA512));
            byte[] raw = mac.doFinal(nonNull(data).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(raw);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Failed to compute HMAC-SHA512", exception);
        }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
