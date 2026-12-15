package dev.khmercraft.auth.service;

/**
 * Any OAuth callback failure that must become a redirect to {@code /login?oauthError=<provider>}
 * (spec §20.1). The message is for logs only and never reaches the client.
 */
public class OAuthFailure extends RuntimeException {

    public OAuthFailure(String message) {
        super(message);
    }

    public OAuthFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
