package dev.khmercraft.support.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Store name and owner from {@code store-service}: the ownership check of every seller route (A-7) and the seller
 * of a buyer case.
 */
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

    /** Empty when the store does not exist; {@code 503 UPSTREAM_UNAVAILABLE} when store-service fails. */
    public Optional<StoreSummary> find(UUID storeId) {
        try {
            return Optional.of(Objects.requireNonNull(
                    storeRestClient.get()
                            .uri("/internal/stores/{id}", storeId)
                            .header(ServiceTokens.HEADER, serviceTokens.mint(STORE_SERVICE))
                            .retrieve()
                            .body(StoreSummary.class),
                    "empty store response"));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        } catch (RestClientException | NullPointerException failed) {
            log.warn("store-service lookup failed for {}: {}", storeId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Store service is temporarily unavailable");
        }
    }
}
