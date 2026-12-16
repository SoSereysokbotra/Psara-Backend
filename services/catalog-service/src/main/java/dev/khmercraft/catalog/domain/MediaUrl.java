package dev.khmercraft.catalog.domain;

import java.net.URI;

/**
 * The only image values a response may carry: an absolute http(s) URL or a same-site path (A-15).
 * Anything else, such as a data URI or a file path, is treated as "no image".
 */
public final class MediaUrl {

    private MediaUrl() {
    }

    public static String publicOrNull(String value) {
        if (value == null || value.startsWith("//")) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            boolean absolute = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
            boolean sameSite = uri.getScheme() == null && value.startsWith("/");
            return (absolute && uri.getHost() != null) || sameSite ? value : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
