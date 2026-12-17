package dev.khmercraft.gateway.config;

import io.netty.util.NetUtil;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Trusted SSR proxy forwarding settings. Off by default; when enabled, fails startup if trusted IPs
 * or the shared secret are missing (A-17).
 */
@ConfigurationProperties(prefix = "khmercraft.gateway.ssr")
public record SsrProxyProperties(
        @DefaultValue("false") boolean enabled,
        List<String> trustedIps,
        @DefaultValue("") String secret,
        @DefaultValue("X-Psara-Client-IP") String clientIpHeader,
        @DefaultValue("X-Psara-Proxy-Secret") String secretHeader) {

    public SsrProxyProperties {
        trustedIps = trustedIps == null
                ? List.of()
                : trustedIps.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (enabled) {
            if (trustedIps.isEmpty()) {
                throw new IllegalStateException(
                        "khmercraft.gateway.ssr.trusted-ips must be configured when SSR forwarding is enabled");
            }
            for (String ip : trustedIps) {
                if (!NetUtil.isValidIpV4Address(ip) && !NetUtil.isValidIpV6Address(ip)) {
                    throw new IllegalStateException(
                            "khmercraft.gateway.ssr.trusted-ips must contain only literal IP addresses: " + ip);
                }
            }
            if (secret == null || secret.isBlank()) {
                throw new IllegalStateException(
                        "khmercraft.gateway.ssr.secret must be configured when SSR forwarding is enabled");
            }
        }
    }
}
