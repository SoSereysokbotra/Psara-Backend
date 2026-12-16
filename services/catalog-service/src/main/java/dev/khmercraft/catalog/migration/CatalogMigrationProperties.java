package dev.khmercraft.catalog.migration;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the {@code migration} profile. None has a default: the job must not start against a
 * database or a media address that nobody chose (A-17).
 *
 * @param mediaOutputDir where decoded photos are written, for the P7 media import
 * @param mediaBaseUrl the address that will serve that directory; photo URLs start with it
 * @param reportFile the reconciliation report
 */
@Validated
@ConfigurationProperties(prefix = "khmercraft.catalog.migration")
public record CatalogMigrationProperties(
        @NotBlank String mongoUri,
        @NotBlank String mongoDatabase,
        @NotBlank String mongoCollection,
        @NotBlank String mediaOutputDir,
        @NotBlank @Pattern(regexp = "^https?://.+[^/]$", message = "must be an http(s) URL without a final slash")
        String mediaBaseUrl,
        @NotBlank String reportFile) {
}
