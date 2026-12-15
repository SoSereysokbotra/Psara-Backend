package dev.khmercraft.security.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.ErrorResponseRenderer;
import dev.khmercraft.common.api.error.RenderedError;
import dev.khmercraft.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Renders security failures through the ADR-0019 dual envelope, so {@code 401}/{@code 403} look
 * like every other platform error: legacy envelope on legacy paths, RFC 9457 on {@code /api/v1}.
 */
public final class SecurityErrorResponseWriter implements AuthenticationEntryPoint, AccessDeniedHandler {

    static final String UNAUTHENTICATED_MESSAGE = "Authentication required";
    static final String STALE_MESSAGE = "Session is no longer valid; please sign in again";
    static final String FORBIDDEN_MESSAGE = "You do not have permission to perform this action";

    private final ErrorResponseRenderer renderer;
    private final ObjectMapper objectMapper;

    public SecurityErrorResponseWriter(ErrorResponseRenderer renderer, ObjectMapper objectMapper) {
        this.renderer = Objects.requireNonNull(renderer, "renderer must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    /**
     * No, expired or unverifiable token on a route that needs a caller; {@code TOKEN_STALE} when the
     * token was valid but judged stale by an {@code AccessTokenStatusCheck}.
     */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        if (Boolean.TRUE.equals(request.getAttribute(PermissiveAccessTokenFilter.STALE_TOKEN_ATTRIBUTE))) {
            // BR-53 / AUTH-9: a verified token minted before the last token_version bump.
            write(request, response, ErrorCode.TOKEN_STALE, STALE_MESSAGE);
            return;
        }
        // API_CONTRACT_STRATEGY §4 lists INVALID_CREDENTIALS for "no/invalid token". See Q-28.
        write(request, response, ErrorCode.INVALID_CREDENTIALS, UNAUTHENTICATED_MESSAGE);
    }

    /** Authenticated caller without the required role (C-3: 403 means wrong role). */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException {
        // TODO(decision): no documented code for "authenticated, wrong role". Default applied:
        // ErrorCode.FORBIDDEN. See open-questions.md Q-28.
        write(request, response, ErrorCode.FORBIDDEN, FORBIDDEN_MESSAGE);
    }

    private void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code, String message)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        RenderedError error = renderer.render(pathWithinApplication(request), code, message);
        response.setStatus(error.status());
        response.setContentType(error.contentType());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), error.body());
    }

    private static String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri.isEmpty() ? "/" : uri;
    }
}
