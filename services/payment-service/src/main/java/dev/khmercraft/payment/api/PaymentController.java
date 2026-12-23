package dev.khmercraft.payment.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.payment.domain.PaymentIntent;
import dev.khmercraft.payment.domain.PaymentIntentStatus;
import dev.khmercraft.payment.domain.Refund;
import dev.khmercraft.payment.domain.RefundStatus;
import dev.khmercraft.payment.service.PaymentApplicationService;
import dev.khmercraft.payment.service.PaymentApplicationService.CheckoutQrResult;
import dev.khmercraft.payment.service.PaymentApplicationService.OrderPaymentStatusResult;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Payments")
@RestController
public class PaymentController {

    private final PaymentApplicationService paymentService;
    private final ObjectMapper objectMapper;

    public PaymentController(PaymentApplicationService paymentService, ObjectMapper objectMapper) {
        this.paymentService = paymentService;
        this.objectMapper = objectMapper;
    }

    public record AbaCheckoutRequest(@NotNull UUID orderId) {
    }

    public record PaywayCallbackPayload(String tran_id, String status, String hash) {
    }

    public record CallbackAck(boolean received) {
    }

    public record PaymentDetailResponse(
            UUID id,
            UUID orderId,
            UUID buyerId,
            BigDecimal amount,
            String currency,
            String method,
            PaymentIntentStatus status,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt) {

        static PaymentDetailResponse from(PaymentIntent intent) {
            return new PaymentDetailResponse(
                    intent.getId(),
                    intent.getOrderId(),
                    intent.getBuyerId(),
                    intent.getAmount(),
                    intent.getCurrency(),
                    intent.getMethod(),
                    intent.getStatus(),
                    intent.getExpiresAt(),
                    intent.getCreatedAt(),
                    intent.getUpdatedAt());
        }
    }

    public record RefundPaymentRequest(
            @DecimalMin("0.01") BigDecimal amount,
            @Size(max = 500) String reason) {
    }

    public record RefundResponse(
            UUID id,
            UUID paymentId,
            UUID orderId,
            BigDecimal amount,
            String reason,
            RefundStatus status,
            Instant createdAt,
            Instant completedAt) {

        static RefundResponse from(Refund refund) {
            return new RefundResponse(
                    refund.getId(),
                    refund.getPaymentId(),
                    refund.getOrderId(),
                    refund.getAmount(),
                    refund.getReason(),
                    refund.getStatus(),
                    refund.getCreatedAt(),
                    refund.getCompletedAt());
        }
    }

    @Operation(summary = "Generate ABA PayWay KHQR payload for an order", operationId = "checkout_1")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/payments/aba-payway/checkout")
    public CheckoutQrResult checkout(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody AbaCheckoutRequest request) {
        return paymentService.checkoutOrder(caller, request.orderId());
    }

    @Operation(summary = "Generate ABA PayWay KHQR payload for an order", operationId = "checkoutV1")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/v1/payments/aba-payway/checkout")
    public CheckoutQrResult checkoutV1(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody AbaCheckoutRequest request) {
        return checkout(caller, request);
    }

    @Operation(summary = "Poll and settle ABA PayWay payment status for an order", operationId = "status")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/api/payments/aba-payway/status/{orderId}")
    public OrderPaymentStatusResult status(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID orderId) {
        return paymentService.getOrderPaymentStatus(caller, orderId);
    }

    @Operation(summary = "Poll and settle ABA PayWay payment status for an order", operationId = "statusV1")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/api/v1/payments/aba-payway/status/{orderId}")
    public OrderPaymentStatusResult statusV1(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID orderId) {
        return status(caller, orderId);
    }

    @Operation(summary = "ABA PayWay server callback (trigger only)", security = {})
    @PostMapping({"/api/payments/aba-payway/callback", "/api/v1/payments/aba-payway/callback"})
    public CallbackAck callback(@RequestBody(required = false) Map<String, Object> body) {
        if (body == null || body.isEmpty()) {
            return new CallbackAck(true);
        }
        String tranId = asString(body.get("tran_id"));
        String status = asString(body.get("status"));
        String hash = asString(body.get("hash"));
        String signedPayload = (tranId != null ? tranId : "") + (status != null ? status : "");
        paymentService.handleCallback(tranId, hash, signedPayload, writeJson(body));
        return new CallbackAck(true);
    }

    @Operation(summary = "Get a payment intent by id (owner or admin)", operationId = "getPayment")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/api/payments/{paymentId}")
    public PaymentDetailResponse getPayment(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID paymentId) {
        return PaymentDetailResponse.from(paymentService.getPayment(caller, paymentId));
    }

    @Operation(summary = "Get a payment intent by id (owner or admin)", operationId = "getPaymentV1")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/api/v1/payments/{paymentId}")
    public PaymentDetailResponse getPaymentV1(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID paymentId) {
        return getPayment(caller, paymentId);
    }

    @Operation(summary = "Refund a settled payment (admin only)", operationId = "refund")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/payments/{paymentId}/refund")
    public RefundResponse refund(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) RefundPaymentRequest request) {
        BigDecimal amount = request != null ? request.amount() : null;
        String reason = request != null ? request.reason() : null;
        return RefundResponse.from(paymentService.refundPayment(caller, paymentId, amount, reason));
    }

    @Operation(summary = "Refund a settled payment (admin only)", operationId = "refundV1")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/v1/payments/{paymentId}/refund")
    public RefundResponse refundV1(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID paymentId,
            @Valid @RequestBody(required = false) RefundPaymentRequest request) {
        return refund(caller, paymentId, request);
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            return null;
        }
    }
}
