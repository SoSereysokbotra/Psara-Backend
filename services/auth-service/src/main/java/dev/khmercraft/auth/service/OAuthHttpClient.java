package dev.khmercraft.auth.service;

import dev.khmercraft.auth.config.OAuthProperties;

/**
 * The only place auth-service talks to an OAuth provider over HTTP. Keeping it behind an interface
 * lets the integration tests drive the full callback flow without real provider credentials.
 */
public interface OAuthHttpClient {

    GoogleTokens exchangeGoogleCode(String code, OAuthProperties.Google config);

    GoogleUserInfo googleUserInfo(String accessToken, OAuthProperties.Google config);

    /** Exchanges a Telegram authorization code for the OIDC id_token. */
    String exchangeTelegramCode(String code, OAuthProperties.Telegram config);

    /** The provider's JWKS document as JSON; the verifier caches it for one hour (spec §8.4). */
    String telegramJwks(OAuthProperties.Telegram config);

    record GoogleTokens(String accessToken, String idToken) {
    }

    record GoogleUserInfo(String subject, String email, boolean emailVerified, String name) {
    }
}
