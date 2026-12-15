package dev.khmercraft.auth.service;

import dev.khmercraft.auth.config.JwtSigningProperties;
import dev.khmercraft.auth.config.OAuthProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

/**
 * Signed, expiring OAuth {@code state} (spec §8.4): an HMAC-SHA256 tag over the provider, a safe
 * {@code returnUrl}, an expiry and a random nonce. The HMAC key is derived from the JWT signing key,
 * so no extra secret is introduced. A tampered, expired or cross-provider state is rejected.
 */
@Service
public class OAuthStateService {

    private static final String HMAC = "HmacSHA256";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SecretKeySpec key;
    private final OAuthProperties properties;
    private final Clock clock;

    public OAuthStateService(
            JwtSigningProperties signingProperties, OAuthProperties properties, Clock clock) {
        this.key = new SecretKeySpec(sha256(signingProperties.privateKey()), HMAC);
        this.properties = properties;
        this.clock = clock;
    }

    public String issue(String provider, String returnUrl) {
        String payload = provider
                + "." + ENCODER.encodeToString(safeReturnUrl(returnUrl).getBytes(StandardCharsets.UTF_8))
                + "." + clock.instant().plus(properties.stateTtl()).getEpochSecond()
                + "." + randomNonce();
        return payload + "." + ENCODER.encodeToString(sign(payload));
    }

    /** Verifies the tag, expiry and provider, and returns the safe return URL. */
    public String verify(String state, String provider) {
        if (state == null || state.isBlank()) {
            throw new OAuthFailure("Missing OAuth state");
        }
        String[] parts = state.split("\\.", -1);
        if (parts.length != 5) {
            throw new OAuthFailure("Malformed OAuth state");
        }
        String payload = String.join(".", parts[0], parts[1], parts[2], parts[3]);
        byte[] presented = decode(parts[4]);
        if (!MessageDigest.isEqual(sign(payload), presented)) {
            throw new OAuthFailure("OAuth state signature mismatch");
        }
        if (!provider.equals(parts[0])) {
            throw new OAuthFailure("OAuth state was issued for another provider");
        }
        long expiresAt;
        try {
            expiresAt = Long.parseLong(parts[2]);
        } catch (NumberFormatException exception) {
            throw new OAuthFailure("Malformed OAuth state expiry", exception);
        }
        if (clock.instant().getEpochSecond() >= expiresAt) {
            throw new OAuthFailure("OAuth state has expired");
        }
        return new String(DECODER.decode(parts[1]), StandardCharsets.UTF_8);
    }

    /**
     * Only a same-origin path is allowed: it must start with a single {@code /}. Anything else
     * (absolute URL, protocol-relative {@code //host}, backslash tricks, control characters) falls
     * back to the site root, so the callback can never become an open redirect.
     */
    static String safeReturnUrl(String raw) {
        if (raw == null) {
            return "/";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()
                || !trimmed.startsWith("/")
                || trimmed.startsWith("//")
                || trimmed.startsWith("/\\")
                || trimmed.contains("\\")
                || trimmed.chars().anyMatch(Character::isISOControl)) {
            return "/";
        }
        return trimmed;
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(key);
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot sign OAuth state", exception);
        }
    }

    private static byte[] decode(String value) {
        try {
            return DECODER.decode(value);
        } catch (IllegalArgumentException exception) {
            throw new OAuthFailure("Malformed OAuth state signature", exception);
        }
    }

    private static String randomNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
