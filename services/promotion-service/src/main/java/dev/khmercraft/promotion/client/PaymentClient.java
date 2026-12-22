package dev.khmercraft.promotion.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Opens a PayWay payment for a slide in {@code payment-service} (P10-T9, BR-47). */
@Component
public class PaymentClient {

    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);
    private static final String PAYMENT_SERVICE = "payment-service";

    private final RestClient paymentRestClient;
    private final ServiceTokens serviceTokens;

    public PaymentClient(RestClient paymentRestClient, ServiceTokens serviceTokens) {
        this.paymentRestClient = paymentRestClient;
        this.serviceTokens = serviceTokens;
    }

    record SlidePaymentRequest(UUID slideId, UUID sellerUserId, BigDecimal amount, String title) {
    }

    /** The QR a seller scans; {@code qrString} is rendered by the client, no base64 image is passed on (A-15). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SlidePayment(
            UUID paymentId,
            String tranId,
            BigDecimal amount,
            String currency,
            String qrString,
            String deeplink,
            String appStore,
            String playStore,
            Instant expiresAt) {
    }

    /**
     * {@code 400 ALREADY_PAID} when payment-service already settled this slide; {@code 503
     * PAYMENT_UNAVAILABLE} when it cannot be reached or PayWay refuses.
     */
    public SlidePayment open(UUID slideId, UUID sellerUserId, BigDecimal amount, String title) {
        try {
            return Objects.requireNonNull(paymentRestClient.post()
                    .uri("/internal/payments/slides")
                    .header(ServiceTokens.HEADER, serviceTokens.mint(PAYMENT_SERVICE))
                    .body(new SlidePaymentRequest(slideId, sellerUserId, amount, title))
                    .retrieve()
                    .body(SlidePayment.class), "empty payment response");
        } catch (HttpClientErrorException refused) {
            if (refused.getStatusCode() == HttpStatus.BAD_REQUEST
                    && refused.getResponseBodyAsString().contains("ALREADY_PAID")) {
                throw new PlatformException(ErrorCode.ALREADY_PAID, "This slide is already paid");
            }
            log.warn("payment-service refused slide payment {}: {}", slideId, refused.getStatusCode());
            throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "Payment is temporarily unavailable");
        } catch (RestClientException | NullPointerException failed) {
            log.warn("payment-service slide payment failed for {}: {}", slideId, failed.getMessage());
            throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "Payment is temporarily unavailable");
        }
    }
}
