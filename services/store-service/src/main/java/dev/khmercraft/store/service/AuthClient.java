package dev.khmercraft.store.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.RequestOrigin;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Internal call to {@code auth-service} during store creation: checks account active/verified status
 * and, when onboarding includes a plan or payment method, flips role to SELLER and returns fresh
 * session cookies.
 */
@Component
public class AuthClient {

    private static final Logger log = LoggerFactory.getLogger(AuthClient.class);
    private static final String AUTH_SERVICE = "auth-service";

    private final RestClient authRestClient;
    private final ServiceTokens serviceTokens;

    public AuthClient(RestClient authRestClient, ServiceTokens serviceTokens) {
        this.authRestClient = authRestClient;
        this.serviceTokens = serviceTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OnboardingResult(boolean roleChanged, List<String> setCookies) {
    }

    /** The caller's address and user agent are forwarded: auth-service records them on the new session. */
    public OnboardingResult completeSellerOnboarding(UUID userId, boolean promoteToSeller, RequestOrigin origin) {
        try {
            return Objects.requireNonNull(
                    authRestClient.post()
                            .uri("/internal/users/{id}/seller-onboarding", userId)
                            .header(ServiceTokens.HEADER, serviceTokens.mint(AUTH_SERVICE))
                            .headers(headers -> {
                                if (origin.ip() != null) {
                                    headers.set("X-Forwarded-For", origin.ip());
                                }
                                if (origin.userAgent() != null) {
                                    headers.set(HttpHeaders.USER_AGENT, origin.userAgent());
                                }
                            })
                            .body(Map.of("promoteToSeller", promoteToSeller))
                            .retrieve()
                            .body(OnboardingResult.class),
                    "empty onboarding response");
        } catch (HttpClientErrorException.Forbidden forbidden) {
            String body = forbidden.getResponseBodyAsString();
            if (body.contains("EMAIL_NOT_VERIFIED")) {
                throw new PlatformException(ErrorCode.EMAIL_NOT_VERIFIED, "Email must be verified first");
            }
            throw new PlatformException(ErrorCode.ACCOUNT_INACTIVE, "Account is not active");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("auth-service onboarding call failed for {}: {}", userId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Auth service is temporarily unavailable");
        }
    }
}
