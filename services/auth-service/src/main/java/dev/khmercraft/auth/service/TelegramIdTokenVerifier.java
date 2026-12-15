package dev.khmercraft.auth.service;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.auth.config.OAuthProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Telegram OIDC verification (spec §8.4): RS256 signature against the provider JWKS (cached one
 * hour), exact issuer, audience containing the client id, unexpired token and a non-blank subject.
 * Any failure is an {@link OAuthFailure} and becomes the documented login redirect.
 */
@Component
public class TelegramIdTokenVerifier {

    private static final Duration JWKS_TTL = Duration.ofHours(1);

    private final OAuthHttpClient httpClient;
    private final Clock clock;

    private volatile CachedJwks cachedJwks;

    public TelegramIdTokenVerifier(OAuthHttpClient httpClient, Clock clock) {
        this.httpClient = httpClient;
        this.clock = clock;
    }

    public TelegramIdentity verify(String idToken, OAuthProperties.Telegram config) {
        if (idToken == null || idToken.isBlank()) {
            throw new OAuthFailure("Missing Telegram id_token");
        }
        try {
            SignedJWT jwt = SignedJWT.parse(idToken);
            if (!JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())) {
                throw new OAuthFailure("Telegram id_token must be RS256");
            }
            try {
                return claims(jwt, config, jwks(config));
            } catch (OAuthFailure failure) {
                // A rotated provider key (or a stale cache) should not lock users out until the
                // TTL expires: drop the cache and try once with a freshly fetched JWKS.
                cachedJwks = null;
                return claims(jwt, config, jwks(config));
            }
        } catch (OAuthFailure failure) {
            throw failure;
        } catch (Exception exception) {
            throw new OAuthFailure("Telegram id_token is invalid", exception);
        }
    }

    private TelegramIdentity claims(
            SignedJWT jwt, OAuthProperties.Telegram config, JWKSet jwks) throws Exception {
        RSAKey signingKey = selectKey(jwks, jwt.getHeader().getKeyID());
        if (!jwt.verify(new RSASSAVerifier(signingKey))) {
            throw new OAuthFailure("Telegram id_token signature is invalid");
        }

        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        if (!config.issuer().equals(claims.getIssuer())) {
            throw new OAuthFailure("Telegram id_token issuer mismatch");
        }
        List<String> audience = claims.getAudience();
        if (audience == null || !audience.contains(config.clientId())) {
            throw new OAuthFailure("Telegram id_token audience mismatch");
        }
        Date expiresAt = claims.getExpirationTime();
        if (expiresAt == null || !expiresAt.toInstant().isAfter(clock.instant())) {
            throw new OAuthFailure("Telegram id_token has expired");
        }
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new OAuthFailure("Telegram id_token has no subject");
        }

        String name = firstNonBlank(
                claims.getStringClaim("name"),
                claims.getStringClaim("preferred_username"),
                "Telegram User");
        return new TelegramIdentity(subject, claims.getStringClaim("email"), name);
    }

    private JWKSet jwks(OAuthProperties.Telegram config) throws Exception {
        CachedJwks cached = cachedJwks;
        if (cached == null || cached.fetchedAt().plus(JWKS_TTL).isBefore(clock.instant())) {
            cached = new CachedJwks(httpClient.telegramJwks(config), clock.instant());
            cachedJwks = cached;
        }
        return JWKSet.parse(cached.json());
    }

    private static RSAKey selectKey(JWKSet jwks, String keyId) {
        List<JWK> keys = jwks.getKeys();
        if (keys.isEmpty()) {
            throw new OAuthFailure("Telegram JWKS has no keys");
        }
        JWK selected = keyId == null
                ? keys.get(0)
                : keys.stream()
                        .filter(key -> keyId.equals(key.getKeyID()))
                        .findFirst()
                        .orElseThrow(() -> new OAuthFailure("Telegram JWKS has no matching key"));
        if (!(selected instanceof RSAKey rsaKey)) {
            throw new OAuthFailure("Telegram JWKS key is not RSA");
        }
        return rsaKey;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "Telegram User";
    }

    /** Verified Telegram identity: {@code sub} is the stable Telegram user id. */
    public record TelegramIdentity(String subject, String email, String name) {
    }

    private record CachedJwks(String json, Instant fetchedAt) {
    }
}
