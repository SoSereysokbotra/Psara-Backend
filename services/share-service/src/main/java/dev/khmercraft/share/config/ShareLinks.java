package dev.khmercraft.share.config;

import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The two hosts a preview names: the website a person lands on and the public API that serves share links and photos.
 * Both are required and must be absolute http(s) URLs, so a misconfigured preview fails startup instead of linking to
 * a wrong host.
 */
@Component
public class ShareLinks {

    private final String webUrl;
    private final String apiUrl;

    public ShareLinks(@Value("${khmercraft.share.web-url}") String webUrl,
            @Value("${khmercraft.share.api-public-url}") String apiUrl) {
        this.webUrl = base("WEB_URL", webUrl);
        this.apiUrl = base("API_PUBLIC_URL", apiUrl);
    }

    /** The website, without a trailing slash. */
    public String web() {
        return webUrl;
    }

    /** The public API, without a trailing slash. */
    public String api() {
        return apiUrl;
    }

    static String base(String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required");
        }
        String trimmed = value.trim().replaceAll("/+$", "");
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))) {
                throw new IllegalStateException(name + " must be an absolute http(s) URL");
            }
        } catch (URISyntaxException malformed) {
            throw new IllegalStateException(name + " must be an absolute http(s) URL", malformed);
        }
        return trimmed;
    }
}
