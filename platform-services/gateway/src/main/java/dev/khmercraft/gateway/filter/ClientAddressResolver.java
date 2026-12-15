package dev.khmercraft.gateway.filter;

import dev.khmercraft.gateway.config.GatewayProperties;
import io.netty.util.NetUtil;
import java.net.InetSocketAddress;
import java.util.List;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

/**
 * The caller's IP address, for rate limits and for the services behind the gateway (BUG-017).
 *
 * <p>By default it is the peer of the connection and forwarded headers are ignored. With
 * {@code TRUST_PROXY=true} the gateway sits behind exactly one reverse proxy, and the address is the
 * last {@code X-Forwarded-For} entry: the one that proxy added. Earlier entries come from the caller
 * and can be forged, so they are never used.
 */
@Component
public class ClientAddressResolver {

    private static final String UNKNOWN = "unknown";

    private final GatewayProperties properties;

    public ClientAddressResolver(GatewayProperties properties) {
        this.properties = properties;
    }

    public String resolve(ServerHttpRequest request) {
        // TODO(decision): one trusted hop, last entry. See Q-59 in docs/decisions/open-questions.md.
        String fromProxy = properties.isTrustProxy() ? lastForwardedFor(request) : null;
        return fromProxy != null ? fromProxy : peer(request);
    }

    private static String lastForwardedFor(ServerHttpRequest request) {
        List<String> values = request.getHeaders().get(ClientAddressHeadersFilter.X_FORWARDED_FOR);
        if (values == null || values.isEmpty()) {
            return null;
        }
        String last = values.getLast();
        String candidate = last.substring(last.lastIndexOf(',') + 1).trim();
        // Literal addresses only: a name would need a DNS lookup on a value from the network.
        return NetUtil.isValidIpV4Address(candidate) || NetUtil.isValidIpV6Address(candidate) ? candidate : null;
    }

    private static String peer(ServerHttpRequest request) {
        InetSocketAddress remote = request.getRemoteAddress();
        return remote == null || remote.getAddress() == null ? UNKNOWN : remote.getAddress().getHostAddress();
    }
}
