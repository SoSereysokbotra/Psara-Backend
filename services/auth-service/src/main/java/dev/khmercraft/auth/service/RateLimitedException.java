package dev.khmercraft.auth.service;

/**
 * A request beyond a documented rate-limit budget (spec §8.6, SECURITY_ARCHITECTURE §5). The web
 * advice renders it as {@code 429 RATE_LIMITED} with a {@code Retry-After} header.
 */
public class RateLimitedException extends RuntimeException {

    private final long retryAfterSeconds;

    public RateLimitedException(long retryAfterSeconds) {
        super("Too many requests");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
