package dev.khmercraft.notification.api;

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
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Renders notification failures through the platform's dual envelope (ADR-0019). */
@RestControllerAdvice
public class NotificationExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(NotificationExceptionHandler.class);

    private final PlatformExceptionHandler handler = new PlatformExceptionHandler();

    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public void propagateSecurityFailure(RuntimeException exception) {
        throw exception;
    }

    /** A stream whose client went away has no body to write into. */
    @ExceptionHandler({AsyncRequestNotUsableException.class, AsyncRequestTimeoutException.class})
    public void ignoreClosedStream() {
        // nothing to send
    }

    @ExceptionHandler({
            NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class})
    public void propagateRoutingFailure(Exception exception) throws Exception {
        throw exception;
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleMalformedParameter(
            MethodArgumentTypeMismatchException exception, HttpServletRequest request) {
        if (exception.getParameter().hasParameterAnnotation(PathVariable.class)) {
            // A malformed id names nothing: 404, as for an unknown or foreign one (A-7).
            ErrorCode code = "storeId".equals(exception.getName()) ? ErrorCode.STORE_NOT_FOUND : ErrorCode.NOT_FOUND;
            return render(request, new PlatformException(code, "Not found"));
        }
        return render(request, new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid query parameters",
                Map.of(exception.getName(), "is malformed")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadableBody(HttpServletRequest request) {
        return render(request, new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid request body"));
    }

    @ExceptionHandler(PlatformException.class)
    public ResponseEntity<Map<String, Object>> handleDomainFailure(
            PlatformException exception, HttpServletRequest request) {
        return render(request, exception);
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
