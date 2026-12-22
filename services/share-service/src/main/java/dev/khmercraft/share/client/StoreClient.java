package dev.khmercraft.share.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** store-service's public store page: it answers open stores only (setup completed), as the legacy share page did. */
@Component
public class StoreClient {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Store(UUID id, String slug, String name, String description, String tagline) {
    }

    private final RestClient storeRestClient;

    public StoreClient(RestClient storeRestClient) {
        this.storeRestClient = storeRestClient;
    }

    public Optional<Store> store(String idOrSlug) {
        try {
            return Optional.of(Objects.requireNonNull(storeRestClient.get()
                    .uri("/api/sellers/stores/{idOrSlug}", idOrSlug)
                    .retrieve()
                    .body(Store.class), "empty store"));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        } catch (RestClientException | NullPointerException failed) {
            throw new UpstreamUnavailableException("store-service did not answer for a store", failed);
        }
    }
}
