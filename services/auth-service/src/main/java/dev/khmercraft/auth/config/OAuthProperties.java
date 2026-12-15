package dev.khmercraft.auth.config;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional OAuth configuration (spec §8.4, §20.1). OAuth is a feature that can be switched off: when
 * a provider's credentials are absent the start endpoint answers {@code 503 OAUTH_NOT_CONFIGURED}
 * instead of failing startup. Provider endpoints have documented defaults so only credentials and
 * the redirect URI need to be supplied.
 *
 * @param stateTtl lifetime of the signed {@code state} value (default 10 minutes)
 */
@ConfigurationProperties(prefix = "khmercraft.oauth")
public record OAuthProperties(Google google, Telegram telegram, Duration stateTtl) {

    public OAuthProperties {
        stateTtl = positiveOr(stateTtl, "khmercraft.oauth.state-ttl", Duration.ofMinutes(10));
    }

    public boolean googleConfigured() {
        return google != null && google.configured();
    }

    public boolean telegramConfigured() {
        return telegram != null && telegram.configured();
    }

    private static Duration positiveOr(Duration value, String property, Duration fallback) {
        Duration resolved = Objects.requireNonNullElse(value, fallback);
        if (resolved.isZero() || resolved.isNegative()) {
            throw new IllegalArgumentException(property + " must be positive");
        }
        return resolved;
    }

    /** Google authorization-code client (spec §8.4). */
    public record Google(
            String clientId,
            String clientSecret,
            String redirectUri,
            String authorizationUri,
            String tokenUri,
            String userInfoUri,
            String scope) {

        public Google {
            authorizationUri = defaultIfBlank(
                    authorizationUri, "https://accounts.google.com/o/oauth2/v2/auth");
            tokenUri = defaultIfBlank(tokenUri, "https://oauth2.googleapis.com/token");
            userInfoUri = defaultIfBlank(userInfoUri, "https://openidconnect.googleapis.com/v1/userinfo");
            scope = defaultIfBlank(scope, "openid email profile");
        }

        public boolean configured() {
            return hasText(clientId) && hasText(clientSecret) && hasText(redirectUri);
        }
    }

    /** Telegram OIDC client (spec §8.4); the id_token is verified against the cached JWKS. */
    public record Telegram(
            String clientId,
            String clientSecret,
            String redirectUri,
            String issuer,
            String jwksUri,
            String authorizationUri,
            String tokenUri,
            String scope) {

        public Telegram {
            issuer = defaultIfBlank(issuer, "https://oauth.telegram.org");
            jwksUri = defaultIfBlank(jwksUri, "https://oauth.telegram.org/.well-known/jwks.json");
            authorizationUri = defaultIfBlank(authorizationUri, "https://oauth.telegram.org/auth");
            tokenUri = defaultIfBlank(tokenUri, "https://oauth.telegram.org/token");
            scope = defaultIfBlank(scope, "openid profile email");
        }

        public boolean configured() {
            return hasText(clientId) && hasText(redirectUri);
        }
    }

    private static String defaultIfBlank(String value, String fallback) {
        return hasText(value) ? value : fallback;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
