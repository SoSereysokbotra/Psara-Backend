package dev.khmercraft.notification.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.security.ServiceTokens;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** A store's owner from store-service, §20.17 {@code GET /internal/stores/{id}}: addressing and the seller feed. */
@Component
public class StoreClient {

    private static final String STORE_SERVICE = "store-service";

    private final RestClient storeRestClient;
    private final ServiceTokens serviceTokens;

    public StoreClient(RestClient storeRestClient, ServiceTokens serviceTokens) {
        this.storeRestClient = storeRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StoreSummary(UUID id, String name, UUID ownerId) {
    }

    /** Empty for an unknown store; any other failure is thrown. */
    public Optional<StoreSummary> find(UUID storeId) {
        try {
            return Optional.ofNullable(storeRestClient.get()
                    .uri("/internal/stores/{id}", storeId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(STORE_SERVICE))
                    .retrieve()
                    .body(StoreSummary.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        }
    }
}
