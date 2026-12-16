package dev.khmercraft.store.shadow;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Settings of the {@code shadow} profile: the legacy API to compare with, and where the report goes. */
@Validated
@ConfigurationProperties(prefix = "khmercraft.store.shadow")
public record StoreShadowProperties(@NotBlank String legacyBaseUrl, @NotBlank String reportFile) {
}
