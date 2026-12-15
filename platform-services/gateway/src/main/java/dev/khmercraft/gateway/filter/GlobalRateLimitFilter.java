package dev.khmercraft.gateway.filter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class GlobalRateLimitFilter implements GlobalFilter, Ordered {

    private static final String RATE_LIMIT_BODY = "{\"error\":{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests\"}}";
    private final Bucket4jRateLimiter rateLimiter;
    private final ClientAddressResolver clientAddressResolver;

    public GlobalRateLimitFilter(Bucket4jRateLimiter rateLimiter, ClientAddressResolver clientAddressResolver) {
        this.rateLimiter = rateLimiter;
        this.clientAddressResolver = clientAddressResolver;
    }

    @Override
    public int getOrder() {
        return -80;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String clientKey = clientKey(exchange);
        return rateLimiter.isAllowed("global", clientKey).flatMap(result -> {
            if (result.isAllowed()) {
                return chain.filter(exchange);
            }
            exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            result.getHeaders().forEach(exchange.getResponse().getHeaders()::set);
            exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
            byte[] body = RATE_LIMIT_BODY.getBytes(StandardCharsets.UTF_8);
            return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(body)));
        });
    }

    private String clientKey(ServerWebExchange exchange) {
        String ip = clientAddressResolver.resolve(exchange.getRequest());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(ip.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the JDK", impossible);
        }
    }
}
