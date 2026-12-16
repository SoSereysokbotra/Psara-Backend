package dev.khmercraft.common.migration;

import dev.khmercraft.common.domain.MediaUrl;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * Turns a photo value of the legacy database into a URL. A data URI is written to a file, which
 * media-service imports in P7, and replaced by the address that will serve it (A-15).
 */
public final class LegacyMedia {

    private final Path directory;
    private final String baseUrl;
    private final Consumer<String> skipped;

    /** @param skipped told about every photo that cannot be carried over, as {@code <id> <field>: reason} */
    public LegacyMedia(Path directory, String baseUrl, Consumer<String> skipped) {
        this.directory = directory;
        this.baseUrl = baseUrl;
        this.skipped = skipped;
    }

    /** @return the URL of the photo, or null when there is none or it cannot be used */
    public String toUrl(String value, String legacyId, String name) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            if (DataUriExtractor.isDataUri(value)) {
                return baseUrl + "/"
                        + DataUriExtractor.extract(value, legacyId + "-" + name, directory).file().getFileName();
            }
            if (MediaUrl.publicOrNull(value) != null) {
                return value;
            }
            skipped.accept(legacyId + " " + name + ": is neither a data URI nor a URL");
        } catch (IllegalArgumentException unusable) {
            skipped.accept(legacyId + " " + name + ": " + unusable.getMessage());
        }
        return null;
    }
}
