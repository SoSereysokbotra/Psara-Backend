package dev.khmercraft.review.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.OwnershipGuard;
import dev.khmercraft.security.ServiceTokens;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Store ownership lookup against {@code store-service}. */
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
    public record StoreSummary(UUID id, UUID ownerId, String name) {
    }

    public StoreSummary requireOwnedStore(UUID storeId, UUID callerId, boolean isAdmin) {
        StoreSummary store;
        try {
            store = Objects.requireNonNull(
                    storeRestClient.get()
                            .uri("/internal/stores/{id}", storeId)
                            .header(ServiceTokens.HEADER, serviceTokens.mint(STORE_SERVICE))
                            .retrieve()
                            .body(StoreSummary.class),
                    "empty store response");
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("store-service lookup failed for {}: {}", storeId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Store service is temporarily unavailable");
        }
        if (!isAdmin) {
            OwnershipGuard.requireOwned(
                    callerId.equals(store.ownerId()), ErrorCode.STORE_NOT_FOUND, "Store not found");
        }
        return store;
    }
}
