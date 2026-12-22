package dev.khmercraft.gateway.filter;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.gateway.config.GatewayProperties;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Request body limits at the edge (spec §10.9, P13-T4): multipart bodies up to {@code max-multipart-body-size}
 * (25 MB), every other body up to {@code max-body-size} (6 MB, room for the legacy base64 image payloads). A declared
 * {@code Content-Length} over the limit is refused before anything reaches a service; a body without one is counted
 * while it streams and the call fails once it passes the limit. Either way the answer is {@code 413 FILE_TOO_LARGE}
 * in the platform envelope. Services keep their own, tighter limits per endpoint.
 * TODO(decision): one limit for every non-multipart body. See Q-128 in docs/decisions/open-questions.md.
 */
@Component
public class RequestSizeFilter implements GlobalFilter, Ordered {

    private final GatewayProperties properties;

    public RequestSizeFilter(GatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    public int getOrder() {
        return -65; // after the rate limit and the security headers, before the JWT pre-check
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        DataSize limit = limitFor(request);
        long declared = request.getHeaders().getContentLength();
        if (declared > limit.toBytes()) {
            return Mono.error(tooLarge(limit));
        }
        if (declared >= 0) {
            return chain.filter(exchange);
        }
        ServerHttpRequest counted = new ServerHttpRequestDecorator(request) {
            @Override
            public Flux<DataBuffer> getBody() {
                AtomicLong total = new AtomicLong();
                return super.getBody().handle((buffer, sink) -> {
                    if (total.addAndGet(buffer.readableByteCount()) > limit.toBytes()) {
                        DataBufferUtils.release(buffer);
                        sink.error(tooLarge(limit));
                    } else {
                        sink.next(buffer);
                    }
                });
            }
        };
        return chain.filter(exchange.mutate().request(counted).build());
    }

    private DataSize limitFor(ServerHttpRequest request) {
        MediaType type = request.getHeaders().getContentType();
        return type != null && "multipart".equalsIgnoreCase(type.getType())
                ? properties.getMaxMultipartBodySize()
                : properties.getMaxBodySize();
    }

    private static PlatformException tooLarge(DataSize limit) {
        return new PlatformException(ErrorCode.FILE_TOO_LARGE,
                "Request body is larger than " + limit.toMegabytes() + " MB",
                Map.of("maxBytes", limit.toBytes()));
    }
}
