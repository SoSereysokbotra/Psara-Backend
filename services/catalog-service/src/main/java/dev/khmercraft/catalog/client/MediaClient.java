package dev.khmercraft.catalog.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.security.ServiceTokens;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Resolves media ids via {@code media-service} (requiring {@code status == READY}) or validates
 * direct CDN URLs. Data URIs are rejected on public product writes (spec §20.2).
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

    public record ResolvedMedia(String url, String thumbnailUrl) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MediaResponse(UUID id, String kind, String status, String url, Map<String, String> variants) {
    }

    public ResolvedMedia resolve(String idOrUrl, String fieldName) {
        if (idOrUrl == null || idOrUrl.isBlank()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid media reference",
                    Map.of(fieldName, "must not be blank"));
        }
        String trimmed = idOrUrl.trim();
        UUID mediaId = tryUuid(trimmed);
        if (mediaId != null) {
            return fetchReadyMedia(mediaId, fieldName);
        }
        String publicUrl = MediaUrl.publicOrNull(trimmed);
        if (publicUrl == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid media reference",
                    Map.of(fieldName, "must be a READY media id or an http/https URL"));
        }
        return new ResolvedMedia(publicUrl, publicUrl);
    }

    private ResolvedMedia fetchReadyMedia(UUID mediaId, String fieldName) {
        MediaResponse response;
        try {
            response = Objects.requireNonNull(
                    mediaRestClient.get()
                            .uri("/internal/media/{id}", mediaId)
                            .header(ServiceTokens.HEADER, serviceTokens.mint(MEDIA_SERVICE))
                            .retrieve()
                            .body(MediaResponse.class),
                    "empty media response");
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Media not found",
                    Map.of(fieldName, "media id does not exist"));
        } catch (RestClientException | NullPointerException failed) {
            log.warn("media-service lookup failed for {}: {}", mediaId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Media service is temporarily unavailable");
        }
        if (!"READY".equalsIgnoreCase(response.status())) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Media is not ready",
                    Map.of(fieldName, "media must have status READY"));
        }
        Map<String, String> variants = response.variants() == null ? Map.of() : response.variants();
        String full = variants.getOrDefault("full", response.url());
        String thumb = variants.getOrDefault("card", variants.getOrDefault("thumb", full));
        if (full == null || full.isBlank()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Media has no URL",
                    Map.of(fieldName, "media has no usable URL"));
        }
        return new ResolvedMedia(full, thumb);
    }

    private static UUID tryUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
