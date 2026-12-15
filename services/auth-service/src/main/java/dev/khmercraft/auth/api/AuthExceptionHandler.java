package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.RateLimitedException;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.api.error.PlatformExceptionHandler;
import dev.khmercraft.common.api.error.RenderedError;
import dev.khmercraft.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Renders every auth failure through the platform's dual envelope (ADR-0019). Bean Validation and
 * unreadable/strict JSON bodies become {@code 422 VALIDATION_ERROR}; domain failures carry their
 * stable code from {@link ErrorCode}.
 *
 * <p>Spring Security's {@link AuthenticationException} and {@link AccessDeniedException} are
 * re-thrown, never rendered here: the security filter chain turns them into {@code 401} / {@code 403}
 * (SECURITY_ARCHITECTURE §13). Catching them in the catch-all made them {@code 500} (BUG-006).
 */
@RestControllerAdvice
public class AuthExceptionHandler {

    private final PlatformExceptionHandler handler = new PlatformExceptionHandler();

    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public void propagateSecurityFailure(RuntimeException exception) {
        throw exception;
    }

    /**
     * Routing failures (unknown path, wrong method or media type) are Spring MVC's to answer with
     * their real status (404/405/415/406); the catch-all below made them 500 (BUG-007).
     */
    @ExceptionHandler({
            NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class})
    public void propagateRoutingFailure(Exception exception) throws Exception {
        throw exception;
    }

    /**
     * Rate limits answer {@code 429 RATE_LIMITED} with the documented {@code Retry-After} header
     * (spec §8.6); the envelope stays the platform's dual shape for the request path.
     */
    @ExceptionHandler(RateLimitedException.class)
    public ResponseEntity<Map<String, Object>> handleRateLimited(
            RateLimitedException exception, HttpServletRequest request) {
        RenderedError rendered = handler.handle(
                request.getRequestURI(),
                new PlatformException(ErrorCode.RATE_LIMITED, "Too many requests"));
        return ResponseEntity.status(rendered.status())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(exception.retryAfterSeconds()))
                .contentType(MediaType.parseMediaType(rendered.contentType()))
                .body(rendered.body());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handle(Exception exception, HttpServletRequest request) {
        RenderedError rendered = handler.handle(request.getRequestURI(), translate(exception));
        return ResponseEntity.status(rendered.status())
                .contentType(MediaType.parseMediaType(rendered.contentType()))
                .body(rendered.body());
    }

    private static Exception translate(Exception exception) {
        if (exception instanceof MethodArgumentNotValidException validationException) {
            Map<String, String> details = new LinkedHashMap<>();
            for (FieldError error : validationException.getBindingResult().getFieldErrors()) {
                details.putIfAbsent(error.getField(), error.getDefaultMessage());
            }
            return new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details);
        }
        if (exception instanceof HttpMessageNotReadableException) {
            // Malformed JSON or an unknown field: the legacy schema is strict (spec §19.5).
            return new PlatformException(ErrorCode.VALIDATION_ERROR, "Malformed request body");
        }
        if (exception instanceof MethodArgumentTypeMismatchException) {
            // A path/query value that does not parse (e.g. a malformed UUID) is a client error.
            return new PlatformException(ErrorCode.VALIDATION_ERROR, "Malformed request parameter");
        }
        return exception;
    }
}
