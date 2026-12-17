package dev.khmercraft.gateway.filter;

import dev.khmercraft.gateway.config.SsrProxyProperties;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Sends the resolved caller address upstream as the only {@code X-Forwarded-For} value and strips
 * internal SSR proxy headers so the shared secret never reaches downstream services (A-16).
 */
@Component
public class ClientAddressHeadersFilter implements HttpHeadersFilter, Ordered {

    static final String X_FORWARDED_FOR = "X-Forwarded-For";

    private final ClientAddressResolver clientAddressResolver;
    private final SsrProxyProperties ssrProperties;

    public ClientAddressHeadersFilter(
            ClientAddressResolver clientAddressResolver, SsrProxyProperties ssrProperties) {
        this.clientAddressResolver = clientAddressResolver;
        this.ssrProperties = ssrProperties;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        HttpHeaders headers = new HttpHeaders();
        headers.addAll(input);
        headers.remove(ssrProperties.secretHeader());
        headers.remove(ssrProperties.clientIpHeader());
        headers.set(X_FORWARDED_FOR, clientAddressResolver.resolve(exchange.getRequest()));
        return headers;
    }
}
