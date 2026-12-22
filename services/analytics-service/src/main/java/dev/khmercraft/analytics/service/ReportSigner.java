package dev.khmercraft.analytics.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Signs report download links (Q-121): HMAC-SHA256 over the job id and expiry, valid for 15 minutes. The link is the
 * only credential, so an admin can hand it to a browser download; a wrong, altered or expired link is 404.
 */
@Component
public class ReportSigner {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int MIN_SECRET_BYTES = 32;

    /** A signed link's parts. */
    public record SignedLink(String path, Instant expiresAt) {
    }

    private final byte[] secret;
    private final Duration ttl;
    private final Clock clock;

    public ReportSigner(@Value("${khmercraft.analytics.reports.url-secret}") String secret,
            @Value("${khmercraft.analytics.reports.url-ttl:15m}") Duration ttl, Clock clock) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("REPORT_URL_SECRET must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public SignedLink link(String basePath, UUID jobId) {
        long expires = clock.instant().plus(ttl).getEpochSecond();
        return new SignedLink(basePath + "/" + jobId + "/download?expires=" + expires + "&signature=" + sign(jobId, expires),
                Instant.ofEpochSecond(expires));
    }

    public boolean valid(UUID jobId, Long expires, String signature) {
        if (expires == null || signature == null || clock.instant().getEpochSecond() > expires) {
            return false;
        }
        return MessageDigest.isEqual(sign(jobId, expires).getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    String sign(UUID jobId, long expires) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            byte[] digest = mac.doFinal((jobId + ":" + expires).getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HmacSHA256 is unavailable", impossible);
        }
    }
}
