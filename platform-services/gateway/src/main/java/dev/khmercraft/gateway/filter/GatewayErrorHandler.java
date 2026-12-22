package dev.khmercraft.gateway.filter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.api.error.PlatformExceptionHandler;
import dev.khmercraft.common.api.error.RenderedError;
import dev.khmercraft.common.domain.ErrorCode;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.support.ServiceUnavailableException;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/**
 * Renders gateway failures in the platform envelope (ADR-0019, BUG-019). An upstream that refuses or
 * drops the call, or whose circuit breaker is open (P13-T5), is {@code 503 UPSTREAM_UNAVAILABLE} (Q-61); the response never names the upstream. A request the
 * gateway itself refuses (a {@link PlatformException}, e.g. a body over the size limit) keeps its own code.
 */
@Component
@Order(-2) // before Spring Boot's default handler (-1)
public class GatewayErrorHandler implements WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GatewayErrorHandler.class);

    private final PlatformExceptionHandler errors = new UpstreamAwareErrors();
    private final ObjectMapper objectMapper;

    public GatewayErrorHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable failure) {
        ServerHttpResponse response = exchange.getResponse();
        // A started response cannot change its status; a ResponseStatusException already has the right one.
        boolean breakerOpen = failure instanceof ServiceUnavailableException;
        if (response.isCommitted()
                || failure instanceof ResponseStatusException && !breakerOpen
                || !(failure instanceof Exception exception)) {
            return Mono.error(failure);
        }
        String path = exchange.getRequest().getPath().value();
        if (failure instanceof PlatformException refused) {
            log.info("Gateway refused request path={} code={}", path, refused.errorCode().code());
        } else if (breakerOpen) {
            log.warn("Circuit open path={}", path);
        } else if (failure instanceof IOException) {
            log.warn("Upstream call failed path={} cause={}", path, failure.getClass().getSimpleName());
        } else {
            log.error("Unexpected gateway failure path={}", path, failure);
        }
        RenderedError error = errors.handle(path, exception);
        response.setStatusCode(HttpStatusCode.valueOf(error.status()));
        response.getHeaders().setContentType(MediaType.parseMediaType(error.contentType()));
        return response.writeWith(Mono.fromCallable(() -> response.bufferFactory().wrap(json(error))));
    }

    private byte[] json(RenderedError error) throws JsonProcessingException {
        return objectMapper.writeValueAsBytes(error.body());
    }

    private static final class UpstreamAwareErrors extends PlatformExceptionHandler {

        @Override
        protected ErrorCode mapServiceException(Exception exception) {
            return exception instanceof IOException || exception instanceof ServiceUnavailableException
                    ? ErrorCode.UPSTREAM_UNAVAILABLE
                    : null;
        }

        @Override
        protected String serviceMessage(Exception exception) {
            return "Service is temporarily unavailable";
        }
    }
}
