package dev.khmercraft.security.web;

import dev.khmercraft.common.audit.RequestOrigin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Reads the {@link RequestOrigin} of the HTTP request on the current thread, for admin audit rows (§21.5, Q-124).
 *
 * <p>Behind the gateway the socket peer is the gateway, which sets {@code X-Forwarded-For} to the one client address
 * it resolved (BUG-017); admin-service forwards that address and the user agent when it calls an owning service's
 * internal route, so the owner records the admin's own origin. Without the header the socket peer is used.
 */
public final class RequestOrigins {

    /** Longest textual IPv6 address (with scope id) accepted from the header. */
    private static final int MAX_ADDRESS_LENGTH = 64;

    private RequestOrigins() {
    }

    /** The origin of the current request, or {@link RequestOrigin#NONE} outside a request. */
    public static RequestOrigin current() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet) {
            return of(servlet.getRequest());
        }
        return RequestOrigin.NONE;
    }

    public static RequestOrigin of(HttpServletRequest request) {
        return new RequestOrigin(clientAddress(request), request.getHeader(HttpHeaders.USER_AGENT));
    }

    /** The first {@code X-Forwarded-For} address when it is plausible, else the socket peer. */
    public static String clientAddress(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null) {
            int comma = forwarded.indexOf(',');
            String candidate = (comma < 0 ? forwarded : forwarded.substring(0, comma)).trim();
            if (!candidate.isEmpty() && candidate.length() <= MAX_ADDRESS_LENGTH) {
                return candidate;
            }
        }
        return request.getRemoteAddr();
    }
}
