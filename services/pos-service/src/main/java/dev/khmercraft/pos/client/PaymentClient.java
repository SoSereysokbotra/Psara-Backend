package dev.khmercraft.pos.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.pos.domain.KhqrMode;
import dev.khmercraft.security.ServiceTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * POS KHQR transactions, kept in {@code payment-service}'s {@code pos_khqr_transactions} (§5.12, P11
 * §2.3, Q-103). Every call names the store, and a transaction of another store is not found (A-7).
 */
@Component
public class PaymentClient {

    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);
    private static final String PAYMENT_SERVICE = "payment-service";
    private static final String BASE = "/internal/payments/pos-khqr";

    private final RestClient paymentRestClient;
    private final ServiceTokens serviceTokens;

    public PaymentClient(RestClient paymentRestClient, ServiceTokens serviceTokens) {
        this.paymentRestClient = paymentRestClient;
        this.serviceTokens = serviceTokens;
    }

    /**
     * A new KHQR. For {@code BAKONG} pos-service built the QR and gives {@code tranId}, {@code qrString} and
     * {@code expiresAt}; for {@code PAYWAY} payment-service asks PayWay and fills them in.
     */
    public record NewTransaction(
            UUID storeId, KhqrMode mode, String tranId, BigDecimal amount, String qrString, Instant expiresAt,
            String label, String customerName, String customerPhone) {
    }

    /** {@code status} is {@code PENDING}, {@code PAID} or {@code EXPIRED}. No base64 image (A-15). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KhqrTransaction(
            String tranId, KhqrMode mode, BigDecimal amount, String currency, String qrString, String deeplink,
            Instant expiresAt, String status, Instant paidAt) {

        public boolean paid() {
            return "PAID".equals(status);
        }
    }

    private record Confirmation(UUID storeId, String source) {
    }

    /** {@code 409 KHQR_NOT_SET_UP} when PayWay is off; {@code 503 PAYMENT_UNAVAILABLE} when it fails. */
    public KhqrTransaction create(NewTransaction transaction) {
        try {
            return Objects.requireNonNull(paymentRestClient.post()
                    .uri(BASE)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(PAYMENT_SERVICE))
                    .body(transaction)
                    .retrieve()
                    .body(KhqrTransaction.class), "empty KHQR response");
        } catch (HttpClientErrorException refused) {
            if (refused.getStatusCode() == HttpStatus.CONFLICT && refused.getResponseBodyAsString().contains("KHQR_NOT_SET_UP")) {
                throw new PlatformException(ErrorCode.KHQR_NOT_SET_UP,
                        "Add your Bakong account (e.g. yourname@aba) in POS settings to accept KHQR");
            }
            throw failed("create", transaction.tranId(), refused);
        } catch (RestClientException | NullPointerException unreachable) {
            throw failed("create", transaction.tranId(), unreachable);
        }
    }

    /** The current status; PayWay is asked while it is pending. Empty when unknown or another store's. */
    public Optional<KhqrTransaction> find(UUID storeId, String tranId) {
        try {
            return Optional.of(Objects.requireNonNull(paymentRestClient.get()
                    .uri(BASE + "/{tranId}?storeId={storeId}", tranId, storeId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(PAYMENT_SERVICE))
                    .retrieve()
                    .body(KhqrTransaction.class), "empty KHQR response"));
        } catch (HttpClientErrorException.NotFound unknown) {
            return Optional.empty();
        } catch (RestClientException | NullPointerException unreachable) {
            throw failed("check", tranId, unreachable);
        }
    }

    /**
     * Marks a pending KHQR paid. {@code MANUAL} is the cashier's word for a Bakong transfer they saw in their
     * banking app; {@code SIMULATED} is the dev-only simulation. Idempotent. Empty when unknown.
     */
    public Optional<KhqrTransaction> confirm(UUID storeId, String tranId, String source) {
        try {
            return Optional.of(Objects.requireNonNull(paymentRestClient.post()
                    .uri(BASE + "/{tranId}/confirm", tranId)
                    .header(ServiceTokens.HEADER, serviceTokens.mint(PAYMENT_SERVICE))
                    .body(new Confirmation(storeId, source))
                    .retrieve()
                    .body(KhqrTransaction.class), "empty KHQR response"));
        } catch (HttpClientErrorException.NotFound unknown) {
            return Optional.empty();
        } catch (HttpClientErrorException refused) {
            if (refused.getStatusCode() == HttpStatus.CONFLICT && refused.getResponseBodyAsString().contains("ILLEGAL_TRANSITION")) {
                throw new PlatformException(ErrorCode.ILLEGAL_TRANSITION, "This KHQR is confirmed by PayWay, not by hand");
            }
            if (refused.getStatusCode() == HttpStatus.CONFLICT) {
                throw new PlatformException(ErrorCode.KHQR_EXPIRED, "This KHQR can no longer be confirmed");
            }
            throw failed("confirm", tranId, refused);
        } catch (RestClientException | NullPointerException unreachable) {
            throw failed("confirm", tranId, unreachable);
        }
    }

    private static PlatformException failed(String action, String tranId, Exception cause) {
        log.warn("payment-service KHQR {} failed for {}: {}", action, tranId, cause.getMessage());
        return new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "Payment is temporarily unavailable");
    }
}
