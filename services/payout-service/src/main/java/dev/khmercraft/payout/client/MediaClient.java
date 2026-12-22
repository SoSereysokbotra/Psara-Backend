package dev.khmercraft.payout.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Converts an uploaded data URL (payout proof, KHQR image) into a stored media URL through
 * {@code media-service}, so payout-service never stores or returns base64 (A-15, Q-79).
 */
@Component
public class MediaClient {

    private static final Logger log = LoggerFactory.getLogger(MediaClient.class);
    private static final String MEDIA_SERVICE = "media-service";

    private final RestClient mediaRestClient;
    private final ServiceTokens serviceTokens;

    public MediaClient(RestClient mediaRestClient, ServiceTokens serviceTokens) {
        this.mediaRestClient = mediaRestClient;
        this.serviceTokens = serviceTokens;
    }

    /** {@code kind} null is media-service's default, an image (JPEG, PNG, WebP). */
    record FromDataUri(UUID ownerUserId, String dataUri, String kind) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Stored(UUID id, String url) {
    }

    /**
     * Stores {@code dataUri} and returns its URL. A file media-service rejects is a {@code 422}
     * on {@code field}; an unreachable media-service is {@code 503 UPSTREAM_UNAVAILABLE}.
     */
    public String store(UUID ownerUserId, String dataUri, String field) {
        return store(ownerUserId, dataUri, field, null);
    }

    /** As {@link #store}, but a PDF is also accepted: payout receipts (BUG-042). */
    public String storeDocument(UUID ownerUserId, String dataUri, String field) {
        return store(ownerUserId, dataUri, field, "DOCUMENT");
    }

    private String store(UUID ownerUserId, String dataUri, String field, String kind) {
        Stored stored;
        try {
            stored = mediaRestClient.post()
                    .uri("/internal/media/from-data-uri")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(MEDIA_SERVICE))
                    .body(new FromDataUri(ownerUserId, dataUri, kind))
                    .retrieve()
                    .body(Stored.class);
        } catch (HttpClientErrorException rejected) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid file",
                    Map.of(field, "must be a supported file up to 5 MB"));
        } catch (RestClientException failed) {
            log.warn("media-service import failed: {}", failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Media service is temporarily unavailable");
        }
        if (stored == null || stored.url() == null || stored.url().isBlank()) {
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Media service is temporarily unavailable");
        }
        return stored.url();
    }
}
