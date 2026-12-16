package dev.khmercraft.common.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DataUriExtractorTest {

    @TempDir
    private Path tempDir;

    @Test
    void extractsALegacyDataUriToASafeFileNameForTheLaterMediaImport() throws Exception {
        byte[] bytes = "legacy-image".getBytes(StandardCharsets.UTF_8);
        String dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes);

        DataUriExtractor.ExtractedImage extracted =
                DataUriExtractor.extract(dataUri, "../legacy/id-2", tempDir);

        assertThat(extracted.mediaType()).isEqualTo("image/png");
        assertThat(extracted.file()).isEqualTo(tempDir.resolve("___legacy_id-2.png"));
        assertThat(Files.readAllBytes(extracted.file())).isEqualTo(bytes);
    }

    @Test
    void tellsDataUrisFromUrls() {
        assertThat(DataUriExtractor.isDataUri("https://cdn.khmercraft.dev/product.webp")).isFalse();
        assertThat(DataUriExtractor.isDataUri("data:image/png;base64,AAAA")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"data:image/svg+xml;base64,PHN2Zz4=", "data:image/png,raw", "data:image/png;base64,%%%"})
    void rejectsUnsupportedTypesAndBrokenContent(String dataUri) {
        assertThatThrownBy(() -> DataUriExtractor.extract(dataUri, "legacy-1", tempDir))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(tempDir).isEmptyDirectory();
    }
}
