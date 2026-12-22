package dev.khmercraft.analytics.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** store-service {@code /internal/stores/**} (§20.17, 2 s): store ownership. Never called inside a transaction (A-6). */
@Component
public class StoreClient {

    private static final Logger log = LoggerFactory.getLogger(StoreClient.class);
    private static final String STORE_SERVICE = "store-service";

    private final RestClient storeRestClient;
    private final ServiceTokens serviceTokens;

    public StoreClient(RestClient storeRestClient, ServiceTokens serviceTokens) {
        this.storeRestClient = storeRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StoreSummary(UUID id, String name, String slug, UUID ownerId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StoreList(List<StoreSummary> stores) {
    }

    /** Empty when the store does not exist; {@code 503 UPSTREAM_UNAVAILABLE} when store-service fails. */
    public Optional<StoreSummary> find(UUID storeId) {
        try {
            return Optional.of(Objects.requireNonNull(storeRestClient.get()
                    .uri("/internal/stores/{id}", storeId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(STORE_SERVICE))
                    .retrieve()
                    .body(StoreSummary.class), "empty store response"));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        } catch (RestClientException | NullPointerException failed) {
            throw unavailable(storeId, failed);
        }
    }

    /** The stores the user owns, oldest first as store-service lists them. */
    public List<StoreSummary> ownedBy(UUID userId) {
        try {
            StoreList list = storeRestClient.get()
                    .uri("/internal/stores/by-owner/{userId}", userId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(STORE_SERVICE))
                    .retrieve()
                    .body(StoreList.class);
            return list == null || list.stores() == null ? List.of() : list.stores();
        } catch (HttpClientErrorException.NotFound notFound) {
            return List.of();
        } catch (RestClientException failed) {
            throw unavailable(userId, failed);
        }
    }

    private static PlatformException unavailable(UUID id, Exception failed) {
        log.warn("store-service lookup failed for {}: {}", id, failed.getMessage());
        return new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Store service is temporarily unavailable");
    }
}
