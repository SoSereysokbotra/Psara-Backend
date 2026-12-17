package dev.khmercraft.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Cutover switch for cart traffic: off, it stays on the legacy upstream (ISS-019). */
@ConfigurationProperties(prefix = "khmercraft.gateway.cart")
public record CartRouteProperties(
        @DefaultValue("false") boolean enabled, @DefaultValue("http://localhost:8086") String uri) {
}
