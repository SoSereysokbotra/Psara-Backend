package dev.khmercraft.auth.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

/**
 * Resolves the client address for rate-limit keys. Behind the gateway the socket peer is the
 * gateway, so the client address is the {@code X-Forwarded-For} value. The gateway sets
 * it to the one address it resolved and drops anything the caller sent (BUG-017). Direct callers
 * fall back to the socket address; only they could forge the header, and this service must not be
 * reachable from outside.
 */
@Component
public class ClientIpResolver {

    /** Longest textual IPv6 address (with scope id) this resolver accepts from the header. */
    private static final int MAX_HEADER_LENGTH = 64;

    public String resolve(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null) {
            int comma = forwarded.indexOf(',');
            String candidate = (comma < 0 ? forwarded : forwarded.substring(0, comma)).trim();
            if (!candidate.isEmpty() && candidate.length() <= MAX_HEADER_LENGTH) {
                return candidate;
            }
        }
        return request.getRemoteAddr();
    }
}
