package dev.khmercraft.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Cutover switch for catalog read traffic: off, it stays on the legacy upstream (ISS-019). */
@ConfigurationProperties(prefix = "khmercraft.gateway.catalog")
public record CatalogRouteProperties(
        @DefaultValue("false") boolean enabled, @DefaultValue("http://localhost:8084") String uri) {
}
