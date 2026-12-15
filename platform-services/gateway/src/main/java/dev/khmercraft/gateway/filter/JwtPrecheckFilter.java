package dev.khmercraft.gateway.filter;

import dev.khmercraft.gateway.config.GatewayJwtProperties;
import java.util.List;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class JwtPrecheckFilter implements GlobalFilter, Ordered {

    private final GatewayJwtProperties properties;
    private final ReactiveJwtDecoder decoder;

    public JwtPrecheckFilter(
            GatewayJwtProperties properties,
            org.springframework.beans.factory.ObjectProvider<ReactiveJwtDecoder> decoderProvider) {
        this.properties = properties;
        this.decoder = decoderProvider.getIfAvailable();
    }

    @Override
    public int getOrder() {
        return -60;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!properties.isEnabled() || decoder == null) {
            return chain.filter(exchange);
        }
        String token = accessToken(exchange.getRequest().getHeaders(), exchange);
        if (token == null) {
            return chain.filter(exchange);
        }
        // Error handling covers the token only. Continuing the chain after an upstream failure would
        // answer 200 for a call that failed, because the exchange is already marked routed (BUG-018).
        return decoder.decode(token)
                .map(jwt -> withTrustedHeaders(exchange, jwt))
                .onErrorReturn(exchange)
                .flatMap(chain::filter);
    }

    private String accessToken(HttpHeaders headers, ServerWebExchange exchange) {
        String authorization = headers.getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return authorization.substring(7).trim();
        }
        return exchange.getRequest().getCookies().getFirst("khmercraft_access") == null
                ? null
                : exchange.getRequest().getCookies().getFirst("khmercraft_access").getValue();
    }

    private ServerWebExchange withTrustedHeaders(ServerWebExchange exchange, Jwt jwt) {
        String role = jwt.getClaimAsString("role");
        Object version = jwt.getClaims().get("ver");
        List<String> trusted = List.of(jwt.getSubject(), role, Long.toString(((Number) version).longValue()));
        return exchange.mutate().request(request -> request.headers(headers -> {
            headers.set("X-User-Id", trusted.get(0));
            headers.set("X-User-Role", trusted.get(1));
            headers.set("X-Token-Version", trusted.get(2));
        })).build();
    }
}
