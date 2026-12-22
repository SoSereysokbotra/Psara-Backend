package dev.khmercraft.admin.api;

import dev.khmercraft.admin.client.UpstreamUnavailableException;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.api.error.PlatformExceptionHandler;
import dev.khmercraft.common.api.error.RenderedError;
import dev.khmercraft.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Renders admin failures through the platform's dual envelope (ADR-0019); never a service name or stack trace. */
@RestControllerAdvice
public class AdminExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AdminExceptionHandler.class);

    private final PlatformExceptionHandler handler = new PlatformExceptionHandler();

    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public void propagateSecurityFailure(RuntimeException exception) {
        throw exception;
    }

    @ExceptionHandler({
            NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class})
    public void propagateRoutingFailure(Exception exception) throws Exception {
        throw exception;
    }

    @ExceptionHandler(PlatformException.class)
    public ResponseEntity<Map<String, Object>> handleDomainFailure(
            PlatformException exception, HttpServletRequest request) {
        return render(request, exception);
    }

    /** A service a read or command needs did not answer: {@code 503}, without naming it (A-16). */
    @ExceptionHandler(UpstreamUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleUpstreamFailure(
            UpstreamUnavailableException exception, HttpServletRequest request) {
        log.warn("{} {} failed: {}", request.getMethod(), request.getRequestURI(), exception.getMessage());
        return render(request, new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE,
                "Service is temporarily unavailable"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("Unexpected failure on {} {}", request.getMethod(), request.getRequestURI(), exception);
        return render(request, exception);
    }

    private ResponseEntity<Map<String, Object>> render(HttpServletRequest request, Exception exception) {
        RenderedError rendered = handler.handle(request.getRequestURI(), exception);
        return ResponseEntity.status(rendered.status())
                .contentType(MediaType.parseMediaType(rendered.contentType()))
                .body(rendered.body());
    }
}
