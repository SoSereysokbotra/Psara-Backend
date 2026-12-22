package dev.khmercraft.gateway.config;

import java.time.Instant;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code Deprecation} and {@code Sunset} headers on legacy paths (P13-T11, C-11, spec §7.2). Off by default: the
 * owner turns them on when the frontend migration starts and picks both dates; when on, a missing date or a sunset
 * that is not after the deprecation fails startup (A-17).
 */
@ConfigurationProperties(prefix = "khmercraft.gateway.deprecation")
public record DeprecationProperties(
        @DefaultValue("false") boolean enabled,
        Instant deprecatedAt,
        Instant sunset) {

    public DeprecationProperties {
        if (enabled) {
            if (deprecatedAt == null || sunset == null) {
                throw new IllegalStateException("khmercraft.gateway.deprecation.deprecated-at and .sunset must be"
                        + " configured when deprecation headers are enabled");
            }
            if (!sunset.isAfter(deprecatedAt)) {
                throw new IllegalStateException(
                        "khmercraft.gateway.deprecation.sunset must be after deprecated-at");
            }
        }
    }
}
