package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.SellerOnboardingService;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /internal/users/{id}/seller-onboarding} (BUG-043, Q-126): store-service asks before it creates a store.
 * Only store-service may call it, since it can start a session for any account: another service's token is
 * {@code 404}, as for a route that does not exist. The client address and user agent are the ones store-service
 * forwards, and are recorded on the new refresh token. Not in the exported OpenAPI document.
 */
@Hidden
@RestController
public class InternalSellerOnboardingController {

    static final String CALLER = "store-service";

    private final SellerOnboardingService onboarding;
    private final SessionCookies cookies;
    private final ClientIpResolver clientIp;
    private final ObjectProvider<ServiceTokens> serviceTokens;

    public InternalSellerOnboardingController(SellerOnboardingService onboarding, SessionCookies cookies,
            ClientIpResolver clientIp, ObjectProvider<ServiceTokens> serviceTokens) {
        this.onboarding = onboarding;
        this.cookies = cookies;
        this.clientIp = clientIp;
        this.serviceTokens = serviceTokens;
    }

    /** {@code promoteToSeller}: the onboarding includes a plan or a payment method. */
    public record OnboardingRequest(Boolean promoteToSeller) {
    }

    /** {@code setCookies} holds the two session cookies when the role changed, else nothing. */
    public record OnboardingResult(boolean roleChanged, List<String> setCookies) {
    }

    @PostMapping("/internal/users/{id}/seller-onboarding")
    public OnboardingResult complete(@PathVariable UUID id, @RequestBody OnboardingRequest body,
            HttpServletRequest request) {
        ServiceTokens tokens = serviceTokens.getIfAvailable();
        boolean fromStore = tokens != null && tokens.verify(request.getHeader(ServiceTokens.HEADER))
                .filter(CALLER::equals).isPresent();
        if (!fromStore) {
            throw new PlatformException(ErrorCode.NOT_FOUND, "Not found");
        }
        if (body.promoteToSeller() == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid onboarding request",
                    Map.of("promoteToSeller", "is required"));
        }
        SellerOnboardingService.Outcome outcome = onboarding.complete(id, body.promoteToSeller(),
                request.getHeader(HttpHeaders.USER_AGENT), clientIp.resolve(request));
        return new OnboardingResult(outcome.roleChanged(),
                outcome.roleChanged() ? cookies.headersFor(outcome.session()) : List.of());
    }
}
