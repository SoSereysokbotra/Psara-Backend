package dev.khmercraft.payment.api;

import dev.khmercraft.payment.service.SubscriptionService;
import dev.khmercraft.payment.service.SubscriptionService.SubscriptionPaymentStatusView;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Parameter;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dev-only simulation endpoint; absent (404) outside the dev profile (P6-T13). */
@Hidden
@Profile("dev")
@RestController
public class DevSubscriptionSimulateController {

    private final SubscriptionService subscriptions;

    public DevSubscriptionSimulateController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @PostMapping("/api/subscriptions/payments/{paymentId}/simulate")
    public SubscriptionPaymentStatusView simulate(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID paymentId) {
        return subscriptions.simulatePayment(caller, paymentId);
    }
}
