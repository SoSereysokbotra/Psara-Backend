package dev.khmercraft.catalog.migration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Writes the image inside a data URI to a file, so that media-service can import it in P7. */
public final class CatalogDataUriExtractor {

    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/jpeg", ".jpg",
            "image/png", ".png",
            "image/webp", ".webp");
    private static final Pattern HEADER = Pattern.compile("^data:([^;,]+);base64,");

    private CatalogDataUriExtractor() {
    }

    /**
     * @param name file name without extension; characters that are unsafe in a path are replaced
     * @throws IllegalArgumentException for a malformed URI, broken base64 or an image type other than
     *     JPEG, PNG and WebP
     */
    public static ExtractedImage extract(String dataUri, String name, Path outputDirectory) {
        Matcher header = HEADER.matcher(dataUri);
        if (!header.find()) {
            throw new IllegalArgumentException("malformed data URI");
        }
        String mediaType = header.group(1).toLowerCase(Locale.ROOT);
        String extension = EXTENSIONS.get(mediaType);
        if (extension == null) {
            throw new IllegalArgumentException("unsupported image type " + mediaType);
        }
        byte[] bytes = Base64.getDecoder().decode(dataUri.substring(header.end()));
        try {
            Files.createDirectories(outputDirectory);
            Path file = outputDirectory.resolve(name.replaceAll("[^A-Za-z0-9_-]", "_") + extension);
            Files.write(file, bytes);
            return new ExtractedImage(file, mediaType);
        } catch (IOException failed) {
            throw new UncheckedIOException("Could not write a catalog image", failed);
        }
    }

    public static boolean isDataUri(String value) {
        return value.startsWith("data:");
    }

    public record ExtractedImage(Path file, String mediaType) {
    }
}
