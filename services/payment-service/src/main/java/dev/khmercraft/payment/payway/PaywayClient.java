package dev.khmercraft.payment.payway;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payment.config.PaywayProperties;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Protocol-only ABA PayWay HTTP adapter (P6-T2, spec §19.7). */
@Component
public class PaywayClient {

    private static final Logger log = LoggerFactory.getLogger(PaywayClient.class);
    private static final DateTimeFormatter REQ_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final int LIFETIME_MINUTES = 30;
    /** ABA's documented limits. The items are only a description, so a long order keeps its first lines. */
    private static final int MAX_ITEMS = 50;
    private static final int MAX_NAME = 100;
    private static final int MAX_PHONE = 20;

    private final RestClient restClient;
    private final PaywayProperties properties;
    private final CircuitBreakerFactory<?, ?> circuitBreakers;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public PaywayClient(
            RestClient paywayRestClient,
            PaywayProperties properties,
            CircuitBreakerFactory<?, ?> circuitBreakers,
            ObjectMapper objectMapper,
            Clock clock) {
        this.restClient = paywayRestClient;
        this.properties = properties;
        this.circuitBreakers = circuitBreakers;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public record ItemLine(String name, int quantity, BigDecimal price) {
    }

    public record PurchaseRequest(
            String tranId,
            BigDecimal amount,
            List<ItemLine> items,
            String firstName,
            String lastName,
            String email,
            String phone) {
    }

    public record PurchaseResult(
            String tranId,
            String qrImage,
            String qrString,
            String deeplink,
            String appStore,
            String playStore,
            Instant expiresAt,
            String rawResponseJson) {
    }

    public enum CheckOutcome {
        PAID,
        PENDING,
        FAILED,
        REFUNDED
    }

    public record CheckResult(CheckOutcome outcome, int paymentStatusCode, String rawResponseJson) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GatewayStatus(String code, String message) {

        /** {@code "00"}, or {@code 0} from the KHQR API, whose codes are numbers. */
        private boolean isSuccess() {
            return "00".equals(code) || "0".equals(code);
        }
    }

    /** ABA documents {@code qr_string} without an image; merchants on its KHQR API get {@code qrString} and an image. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PurchaseGatewayResponse(
            GatewayStatus status,
            @JsonAlias("qr_image") String qrImage,
            @JsonAlias("qr_string") String qrString,
            String abapay_deeplink,
            String app_store,
            String play_store) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CheckTransactionData(Integer payment_status_code) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CheckTransactionResponse(GatewayStatus status, CheckTransactionData data) {
    }

    public PurchaseResult purchase(PurchaseRequest request) {
        if (!properties.enabled()) {
            throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "ABA PayWay is currently disabled");
        }
        Instant now = clock.instant();
        String reqTime = REQ_TIME.format(now);
        String amountStr = request.amount().setScale(2, RoundingMode.HALF_UP).toPlainString();

        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("req_time", reqTime);
        fields.put("merchant_id", properties.merchantId());
        fields.put("tran_id", request.tranId());
        fields.put("amount", amountStr);
        fields.put("items", base64Json(request.items().stream().limit(MAX_ITEMS).toList()));
        fields.put("shipping", "");
        fields.put("firstname", shorten(request.firstName()));
        fields.put("lastname", shorten(request.lastName()));
        fields.put("email", nonNull(request.email()));
        fields.put("phone", phoneOrEmpty(request.phone()));
        fields.put("type", "purchase");
        fields.put("payment_option", "abapay_khqr_deeplink");
        fields.put("return_url", base64(properties.callbackUrl()));
        fields.put("cancel_url", base64(properties.webCancelUrl()));
        fields.put("continue_success_url", base64(properties.webSuccessUrl()));
        fields.put("return_deeplink", base64Json(Map.of("web_url", properties.webSuccessUrl())));
        fields.put("currency", "USD");
        fields.put("custom_fields", "");
        fields.put("return_params", "");
        fields.put("payout", "");
        fields.put("lifetime", String.valueOf(LIFETIME_MINUTES));
        fields.put("additional_params", "");
        fields.put("google_pay_token", "");
        fields.put("skip_success_page", "");

        String hash = PaywaySigner.signPurchase(fields, properties.apiKey());
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        for (String key : PaywaySigner.PURCHASE_FIELD_ORDER) {
            String value = fields.get(key);
            if (value != null && !value.isEmpty()) {
                form.add(key, value);
            }
        }
        form.add("hash", hash);

        PurchaseGatewayResponse response;
        try {
            response = call(() -> restClient.post()
                    .uri("/api/payment-gateway/v1/payments/purchase")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, PaywayClient::readRefusalAsAnswer)
                    .body(PurchaseGatewayResponse.class));
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("PayWay purchase request failed for tranId {}: {}", request.tranId(), unavailable.getMessage());
            throw new PlatformException(ErrorCode.PAYWAY_REQUEST_FAILED, "PayWay gateway request failed");
        }
        if (response == null || response.status() == null || !response.status().isSuccess()) {
            log.warn("PayWay rejected purchase for tranId {}: {}", request.tranId(), reason(response == null ? null : response.status()));
            throw new PlatformException(ErrorCode.PAYWAY_REQUEST_FAILED, "PayWay rejected payment request");
        }
        if (response.qrString() == null || response.qrString().isBlank()) {
            log.warn("PayWay accepted purchase for tranId {} without a QR", request.tranId());
            throw new PlatformException(ErrorCode.PAYWAY_REQUEST_FAILED, "PayWay did not return a payment QR");
        }
        return new PurchaseResult(
                request.tranId(),
                response.qrImage(),
                response.qrString(),
                response.abapay_deeplink(),
                response.app_store(),
                response.play_store(),
                now.plusSeconds(LIFETIME_MINUTES * 60L),
                writeJson(response));
    }

    public CheckResult checkTransaction(String tranId) {
        if (!properties.enabled()) {
            throw new PlatformException(ErrorCode.PAYMENT_UNAVAILABLE, "ABA PayWay is currently disabled");
        }
        String reqTime = REQ_TIME.format(clock.instant());
        String hash = PaywaySigner.signCheckTransaction(reqTime, properties.merchantId(), tranId, properties.apiKey());
        Map<String, String> body = Map.of(
                "req_time", reqTime,
                "merchant_id", properties.merchantId(),
                "tran_id", tranId,
                "hash", hash);

        CheckTransactionResponse response;
        try {
            response = call(() -> restClient.post()
                    .uri("/api/payment-gateway/v1/payments/check-transaction-2")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, PaywayClient::readRefusalAsAnswer)
                    .body(CheckTransactionResponse.class));
        } catch (RestClientException | CallNotPermittedException unavailable) {
            log.warn("PayWay check-transaction-2 failed for tranId {}: {}", tranId, unavailable.getMessage());
            throw new PlatformException(ErrorCode.PAYWAY_REQUEST_FAILED, "PayWay status check failed");
        }
        if (response == null || response.status() == null) {
            throw new PlatformException(ErrorCode.PAYWAY_REQUEST_FAILED, "Empty PayWay status response");
        }
        if ("6".equals(response.status().code()) || "06".equals(response.status().code())) {
            return new CheckResult(CheckOutcome.PENDING, 2, writeJson(response));
        }
        if (!response.status().isSuccess() || response.data() == null
                || response.data().payment_status_code() == null) {
            log.warn("PayWay rejected check-transaction-2 for tranId {}: {}", tranId, reason(response.status()));
            throw new PlatformException(ErrorCode.PAYWAY_REQUEST_FAILED, "PayWay status lookup rejected");
        }
        int code = response.data().payment_status_code();
        CheckOutcome outcome = switch (code) {
            case 0 -> CheckOutcome.PAID;
            case 2 -> CheckOutcome.PENDING;
            case 4 -> CheckOutcome.REFUNDED;
            case 3, 7 -> CheckOutcome.FAILED;
            default -> CheckOutcome.PENDING;
        };
        return new CheckResult(outcome, code, writeJson(response));
    }

    /**
     * ABA refuses a request with HTTP 403 and the reason in the body, so a 4xx is read like any other answer: it is
     * logged with ABA's code and does not count as an outage for the circuit breaker, which lookups share.
     */
    private static void readRefusalAsAnswer(HttpRequest request, ClientHttpResponse refusal) {
        // Not an exception; the callers look at status.code.
    }

    private static String reason(GatewayStatus status) {
        return status == null ? "empty PayWay response" : "code " + status.code() + ", " + status.message();
    }

    private <T> T call(Supplier<T> supplier) {
        try {
            return circuitBreakers.create("payment-payway").run(supplier::get);
        } catch (NoFallbackAvailableException wrapper) {
            Throwable cause = wrapper.getCause();
            if (cause instanceof CallNotPermittedException notPermitted) {
                throw notPermitted;
            }
            if (cause instanceof RestClientException restError) {
                throw restError;
            }
            if (cause instanceof TimeoutException timeout) {
                throw new RestClientException("PayWay call timed out", timeout);
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RestClientException("PayWay call failed", cause);
        }
    }

    private String base64Json(Object value) {
        return base64(writeJson(value));
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize JSON", exception);
        }
    }

    private static String base64(String raw) {
        return Base64.getEncoder().encodeToString(nonNull(raw).getBytes(StandardCharsets.UTF_8));
    }

    private static String shorten(String name) {
        String value = nonNull(name);
        return value.length() > MAX_NAME ? value.substring(0, MAX_NAME) : value;
    }

    private static String phoneOrEmpty(String phone) {
        String value = nonNull(phone);
        return value.length() > MAX_PHONE ? "" : value;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
