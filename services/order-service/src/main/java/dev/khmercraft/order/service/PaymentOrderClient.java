package dev.khmercraft.order.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Payment-service client for ABA_PAYWAY intent creation.
 * Disabled by default until P6 (payment-service) is built; fails closed with 503 PAYMENT_UNAVAILABLE.
 */
@Component
public class PaymentOrderClient {

    private static final Logger log = LoggerFactory.getLogger(PaymentOrderClient.class);
    private static final String PAYMENT = "payment-service";

    private final RestClient restClient;
    private final ServiceTokens serviceTokens;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;
    private final boolean enabled;

    public PaymentOrderClient(
            RestClient paymentRestClient,
            ServiceTokens serviceTokens,
            CircuitBreakerFactory<?, ?> circuitBreakers,
            @Value("${khmercraft.order.payment-enabled:false}") boolean enabled) {
        this.restClient = paymentRestClient;
        this.serviceTokens = serviceTokens;
        this.circuitBreakers = circuitBreakers;
        this.enabled = enabled;
    }

    private record CreatePaymentRequest(UUID orderId, String orderNumber, UUID buyerId, BigDecimal amount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaymentIntent(String tranId, String qrImage, String qrString, String deeplink) {
    }

    public PaymentIntent createPaymentIntent(UUID orderId, String orderNumber, UUID buyerId, BigDecimal amount) {
        if (!enabled) {
            throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "Online payment is temporarily unavailable");
        }
        try {
            PaymentIntent intent = call(() -> restClient.post()
                    .uri("/internal/payments")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(PAYMENT))
                    .body(new CreatePaymentRequest(orderId, orderNumber, buyerId, amount))
                    .retrieve()
                    .body(PaymentIntent.class));
            if (intent == null || intent.tranId() == null || intent.tranId().isBlank()) {
                throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "Online payment is temporarily unavailable");
            }
            return intent;
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("Payment service unavailable for order {}: {}", orderId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "Online payment is temporarily unavailable");
        }
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("order-payment").run(supplier::get);
        } catch (NoFallbackAvailableException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof CallNotPermittedException notPermitted) {
                throw notPermitted;
            }
            if (cause instanceof RestClientException restError) {
                throw restError;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("Payment call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("Payment call failed", cause);
        }
    }
}
