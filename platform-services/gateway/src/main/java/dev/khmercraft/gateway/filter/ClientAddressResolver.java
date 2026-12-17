package dev.khmercraft.gateway.filter;

import dev.khmercraft.gateway.config.GatewayProperties;
import dev.khmercraft.gateway.config.SsrProxyProperties;
import io.netty.util.NetUtil;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

/**
 * The caller's IP address, for rate limits and for the services behind the gateway (BUG-017).
 *
 * <p>By default it is the peer of the connection and forwarded headers are ignored. With
 * {@code GATEWAY_SSR_FORWARDING_ENABLED=true}, a configured Next.js SSR server IP sending a valid
 * {@code SSR_PROXY_SECRET} may forward the visitor's literal IP in {@code X-Psara-Client-IP}. With
 * {@code TRUST_PROXY=true} the gateway sits behind exactly one reverse proxy, and the address is the
 * last {@code X-Forwarded-For} entry: the one that proxy added.
 */
@Component
public class ClientAddressResolver {

    private static final String UNKNOWN = "unknown";

    private final GatewayProperties properties;
    private final SsrProxyProperties ssrProperties;

    public ClientAddressResolver(GatewayProperties properties, SsrProxyProperties ssrProperties) {
        this.properties = properties;
        this.ssrProperties = ssrProperties;
    }

    public String resolve(ServerHttpRequest request) {
        String peerIp = peer(request);
        String fromSsr = resolveFromSsrProxy(request, peerIp);
        if (fromSsr != null) {
            return fromSsr;
        }
        // TODO(decision): one trusted hop, last entry. See Q-59 in docs/decisions/open-questions.md.
        String fromProxy = properties.isTrustProxy() ? lastForwardedFor(request) : null;
        return fromProxy != null ? fromProxy : peerIp;
    }

    private String resolveFromSsrProxy(ServerHttpRequest request, String peerIp) {
        if (!ssrProperties.enabled() || !ssrProperties.trustedIps().contains(peerIp)) {
            return null;
        }
        String suppliedSecret = request.getHeaders().getFirst(ssrProperties.secretHeader());
        if (suppliedSecret == null || !MessageDigest.isEqual(
                suppliedSecret.getBytes(StandardCharsets.UTF_8),
                ssrProperties.secret().getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        String candidate = request.getHeaders().getFirst(ssrProperties.clientIpHeader());
        if (candidate == null) {
            return null;
        }
        String trimmed = candidate.trim();
        return NetUtil.isValidIpV4Address(trimmed) || NetUtil.isValidIpV6Address(trimmed) ? trimmed : null;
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
