package dev.khmercraft.gateway.config;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * One cutover switch and address per service ({@code khmercraft.gateway.routes.<service>}): while a switch is off,
 * that service's paths stay on the legacy upstream (ISS-016, ISS-019, P13). A service's reads and writes move
 * together (Q-127). Every service in {@link RouteTable} must have an entry, or the gateway does not start.
 */
@ConfigurationProperties(prefix = "khmercraft.gateway")
public record ServiceRouteProperties(Map<String, Target> routes) {

    public ServiceRouteProperties {
        routes = routes == null ? Map.of() : Map.copyOf(routes);
    }

    /** {@code uri} is required when {@code enabled}. */
    public record Target(boolean enabled, String uri) {
    }
}
