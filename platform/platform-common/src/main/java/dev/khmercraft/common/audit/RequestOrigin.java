package dev.khmercraft.common.audit;

/**
 * Where an admin request came from, for the audit row (§21.5): the client address and its user agent. Both are
 * {@code null} when unknown, e.g. for work that no HTTP request started.
 */
public record RequestOrigin(String ip, String userAgent) {

    public static final RequestOrigin NONE = new RequestOrigin(null, null);
}
