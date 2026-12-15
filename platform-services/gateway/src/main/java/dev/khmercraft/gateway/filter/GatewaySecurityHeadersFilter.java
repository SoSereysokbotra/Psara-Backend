package dev.khmercraft.gateway.filter;

import java.net.URI;
import java.util.Set;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
public class GatewaySecurityHeadersFilter implements GlobalFilter, Ordered {

    private static final Set<String> USER_HEADERS = Set.of("X-User-Id", "X-User-Role", "X-Token-Version");

    /** Either cookie authenticates a mutation: the refresh cookie alone can refresh or log out. */
    private static final Set<String> SESSION_COOKIES = Set.of("khmercraft_access", "khmercraft_refresh");

    private final CorsConfigurationSource corsConfigurationSource;

    public GatewaySecurityHeadersFilter(CorsConfigurationSource corsConfigurationSource) {
        this.corsConfigurationSource = corsConfigurationSource;
    }

    @Override
    public int getOrder() {
        return -70;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> USER_HEADERS.forEach(headers::remove))
                .build();

        if (isCookieMutation(request) && !fromTrustedOrigin(exchange, request)) {
            exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
            return exchange.getResponse().setComplete();
        }
        return chain.filter(exchange.mutate().request(request).build());
    }

    private boolean isCookieMutation(ServerHttpRequest request) {
        HttpMethod method = request.getMethod();
        if (method == null || method == HttpMethod.GET || method == HttpMethod.HEAD || method == HttpMethod.OPTIONS) {
            return false;
        }
        return SESSION_COOKIES.stream().anyMatch(request.getCookies()::containsKey);
    }

    /** CSRF check: the gateway's own origin, or one on the CORS allowlist ({@code CORS_ALLOWED_ORIGINS}). */
    private boolean fromTrustedOrigin(ServerWebExchange exchange, ServerHttpRequest request) {
        String supplied = request.getHeaders().getOrigin();
        if (supplied == null) {
            String referer = request.getHeaders().getFirst("Referer");
            if (referer == null) {
                return false;
            }
            supplied = referer;
        }
        try {
            URI origin = URI.create(supplied);
            if (origin.getScheme() == null || origin.getHost() == null) {
                return false;
            }
            return sameOrigin(origin, request.getURI()) || onCorsAllowlist(exchange, origin);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private boolean sameOrigin(URI origin, URI requestUri) {
        return origin.getScheme().equalsIgnoreCase(requestUri.getScheme())
                && origin.getHost().equalsIgnoreCase(requestUri.getHost())
                && effectivePort(origin) == effectivePort(requestUri);
    }

    private boolean onCorsAllowlist(ServerWebExchange exchange, URI origin) {
        CorsConfiguration cors = corsConfigurationSource.getCorsConfiguration(exchange);
        // Rebuilt from the parsed parts: a Referer also carries a path, which is never compared.
        String value = origin.getScheme() + "://" + origin.getHost()
                + (origin.getPort() >= 0 ? ":" + origin.getPort() : "");
        return cors != null && cors.checkOrigin(value) != null;
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
}
