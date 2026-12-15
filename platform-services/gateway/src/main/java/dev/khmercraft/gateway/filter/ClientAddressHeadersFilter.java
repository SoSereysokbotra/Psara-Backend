package dev.khmercraft.gateway.filter;

import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/**
 * Sends the resolved caller address upstream as the only {@code X-Forwarded-For} value. Runs last:
 * Spring Cloud Gateway first removes every forwarded header, because it has no trusted proxies.
 */
@Component
public class ClientAddressHeadersFilter implements HttpHeadersFilter, Ordered {

    static final String X_FORWARDED_FOR = "X-Forwarded-For";

    private final ClientAddressResolver clientAddressResolver;

    public ClientAddressHeadersFilter(ClientAddressResolver clientAddressResolver) {
        this.clientAddressResolver = clientAddressResolver;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public HttpHeaders filter(HttpHeaders input, ServerWebExchange exchange) {
        HttpHeaders headers = new HttpHeaders();
        headers.addAll(input);
        headers.set(X_FORWARDED_FOR, clientAddressResolver.resolve(exchange.getRequest()));
        return headers;
    }
}
