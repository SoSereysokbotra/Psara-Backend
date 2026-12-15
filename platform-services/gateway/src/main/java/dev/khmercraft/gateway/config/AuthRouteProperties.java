package dev.khmercraft.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Cutover switch for identity traffic: off, it stays on the legacy upstream (ISS-016). */
@ConfigurationProperties(prefix = "khmercraft.gateway.auth")
public record AuthRouteProperties(
        @DefaultValue("false") boolean enabled, @DefaultValue("http://localhost:8082") String uri) {
}
