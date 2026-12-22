package dev.khmercraft.promotion.service;

import dev.khmercraft.promotion.client.MediaClient;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Slide images and campaign banners: a hosted URL, a site path, or an uploaded image data URL
 * (the legacy rule). An upload is stored by media-service and only its URL is kept (A-15).
 */
@Component
class ImageInput {

    static final int MAX_DATA_URL = 5_000_000;
    private static final int MAX_URL = 2_048;
    private static final Pattern HOSTED = Pattern.compile("^https?://\\S+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATA_IMAGE = Pattern.compile("^data:image/[a-z0-9.+-]+;base64,", Pattern.CASE_INSENSITIVE);

    private final MediaClient media;

    ImageInput(MediaClient media) {
        this.media = media;
    }

    /** Checks the shape only, so every field error is reported before anything is uploaded. */
    static void check(Problems problems, String field, String value) {
        if (value == null) {
            return;
        }
        if (DATA_IMAGE.matcher(value).find()) {
            if (value.length() > MAX_DATA_URL) {
                problems.add(field, "must be an image up to 5 MB");
            }
        } else if (value.length() > MAX_URL || !(HOSTED.matcher(value).matches() || isPath(value))) {
            problems.add(field, "must be an image URL or an uploaded image");
        }
    }

    /** The URL to store: the value itself, or the media URL of an upload. Call after {@link #check}. */
    String store(UUID owner, String field, String value) {
        if (value != null && DATA_IMAGE.matcher(value).find()) {
            return media.store(owner, value, field);
        }
        return value;
    }

    private static boolean isPath(String value) {
        return value.startsWith("/") && !value.startsWith("//") && !value.contains(" ");
    }
}
