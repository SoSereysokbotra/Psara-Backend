package dev.khmercraft.common.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LegacyMediaTest {

    @TempDir
    private Path directory;

    private final List<String> skipped = new ArrayList<>();
    private LegacyMedia media;

    @BeforeEach
    void mediaInATemporaryDirectory() {
        media = new LegacyMedia(directory, "https://media.test", skipped::add);
    }

    @Test
    void aDataUriBecomesAFileAndAUrlStaysAsItIs() {
        assertThat(media.toUrl("data:image/png;base64,AAAA", "65a1", "logo"))
                .isEqualTo("https://media.test/65a1-logo.png");
        assertThat(directory.resolve("65a1-logo.png")).exists();
        assertThat(media.toUrl("https://cdn.test/a.webp", "65a1", "logo")).isEqualTo("https://cdn.test/a.webp");
        assertThat(media.toUrl(null, "65a1", "logo")).isNull();
        assertThat(media.toUrl("", "65a1", "logo")).isNull();
        assertThat(skipped).isEmpty();
    }

    @Test
    void anUnusablePhotoIsReported() {
        assertThat(media.toUrl("data:image/gif;base64,AAAA", "65a1", "logo")).isNull();
        assertThat(media.toUrl("uploads/a.png", "65a1", "banner")).isNull();
        assertThat(skipped).containsExactly("65a1 logo: unsupported image type image/gif",
                "65a1 banner: is neither a data URI nor a URL");
    }
}
