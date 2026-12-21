package dev.khmercraft.order.api;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.api.error.PlatformExceptionHandler;
import dev.khmercraft.common.api.error.RenderedError;
import dev.khmercraft.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class OrderExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(OrderExceptionHandler.class);

    private final PlatformExceptionHandler handler = new PlatformExceptionHandler();

    @ExceptionHandler({AuthenticationException.class, AccessDeniedException.class})
    public void propagateSecurityFailure(RuntimeException exception) {
        throw exception;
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
        return render(request, new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid request parameters",
                Map.of(exception.getName(), "is malformed")));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidBody(
            MethodArgumentNotValidException exception, HttpServletRequest request) {
        Map<String, String> details = new LinkedHashMap<>();
        for (FieldError error : exception.getBindingResult().getFieldErrors()) {
            details.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        return render(request, new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed", details));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadableBody(HttpServletRequest request) {
        return render(request, new PlatformException(ErrorCode.VALIDATION_ERROR, "Malformed request body"));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> handleConcurrentUpdate(
            OptimisticLockingFailureException exception, HttpServletRequest request) {
        return render(request, new PlatformException(
                ErrorCode.ALREADY_IN_STATUS, "Order was updated by another request"));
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
