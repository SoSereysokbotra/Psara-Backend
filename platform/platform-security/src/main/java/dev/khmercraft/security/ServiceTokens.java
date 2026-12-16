package dev.khmercraft.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/**
 * How one service proves itself to another on {@code /internal/**} (ADR-0025): an HS256 token that
 * names the caller and the one service it is meant for, and that lives for a minute. It is sent in
 * its own header, so it can never be mistaken for a user's access token.
 */
public final class ServiceTokens {

    public static final String HEADER = "X-Service-Token";

    private static final Duration LIFETIME = Duration.ofSeconds(60);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);
    private static final int MIN_SECRET_BYTES = 32;

    private final String serviceName;
    private final byte[] secret;
    private final Clock clock;

    /** @throws IllegalArgumentException for a missing name or a secret shorter than 32 bytes (A-17) */
    public ServiceTokens(String serviceName, String secret, Clock clock) {
        if (serviceName == null || serviceName.isBlank()) {
            throw new IllegalArgumentException("spring.application.name must be set");
        }
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("khmercraft.security.service-token.secret must have at least "
                    + MIN_SECRET_BYTES + " bytes");
        }
        this.serviceName = serviceName;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    /** A token with which this service can call {@code audience}, and nobody else. */
    public String mint(String audience) {
        Instant now = clock.instant();
        SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .issuer(serviceName)
                .audience(audience)
                .expirationTime(Date.from(now.plus(LIFETIME)))
                .build());
        try {
            token.sign(new MACSigner(secret));
        } catch (JOSEException failed) {
            throw new IllegalStateException("Could not sign a service token", failed);
        }
        return token.serialize();
    }

    /** The calling service, or empty when the token is missing, forged, expired or meant for another service. */
    public Optional<String> verify(String token) {
        if (token == null) {
            return Optional.empty();
        }
        try {
            SignedJWT parsed = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(parsed.getHeader().getAlgorithm())
                    || !parsed.verify(new MACVerifier(secret))) {
                return Optional.empty();
            }
            JWTClaimsSet claims = parsed.getJWTClaimsSet();
            Date expiry = claims.getExpirationTime();
            boolean current = expiry != null && clock.instant().isBefore(expiry.toInstant().plus(CLOCK_SKEW));
            return current && claims.getAudience().equals(List.of(serviceName))
                    ? Optional.ofNullable(claims.getIssuer())
                    : Optional.empty();
        } catch (ParseException | JOSEException unreadable) {
            return Optional.empty();
        }
    }
}
