package dev.khmercraft.auth.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;

/** BR-54: six-digit verification codes, hashed at rest, valid for 10 minutes, at most 5 attempts. */
public final class VerificationCodes {

    /** BR-54 validity window. */
    public static final Duration TTL = Duration.ofMinutes(10);

    /** BR-54 attempt budget: a code can be tried at most 5 times before it must be re-issued. */
    public static final int MAX_ATTEMPTS = 5;

    private static final int BOUND = 1_000_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private VerificationCodes() {
    }

    /** A uniformly random 6-digit code, zero-padded (for example {@code 004217}). */
    public static String generate() {
        return String.format("%06d", RANDOM.nextInt(BOUND));
    }

    /** Constant-time comparison of a supplied code against the stored hash (BR-54). */
    public static boolean matches(String suppliedCode, String storedHash) {
        if (suppliedCode == null || storedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(
                hash(suppliedCode).getBytes(StandardCharsets.US_ASCII),
                storedHash.getBytes(StandardCharsets.US_ASCII));
    }

    /** SHA-256 of the code, hex encoded to fill the {@code CHAR(64)} column. */
    public static String hash(String code) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the JLS", e);
        }
    }
}
