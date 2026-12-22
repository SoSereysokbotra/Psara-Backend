package dev.khmercraft.notification.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.security.ServiceTokens;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** A recipient's address and name from auth-service, §20.17 {@code GET /internal/users/{id}}. */
@Component
public class AuthClient {

    private static final String AUTH_SERVICE = "auth-service";

    private final RestClient authRestClient;
    private final ServiceTokens serviceTokens;

    public AuthClient(RestClient authRestClient, ServiceTokens serviceTokens) {
        this.authRestClient = authRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserContact(UUID id, String name, String email, String status) {
    }

    /** Empty for an unknown user; any other failure is thrown, so the dispatch is retried. */
    public Optional<UserContact> find(UUID userId) {
        try {
            return Optional.ofNullable(authRestClient.get()
                    .uri("/internal/users/{id}", userId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(AUTH_SERVICE))
                    .retrieve()
                    .body(UserContact.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        }
    }
}
