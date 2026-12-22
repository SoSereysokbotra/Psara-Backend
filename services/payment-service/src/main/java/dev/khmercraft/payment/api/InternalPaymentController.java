package dev.khmercraft.payment.api;

import dev.khmercraft.payment.service.PaymentApplicationService;
import dev.khmercraft.payment.service.PaymentApplicationService.CheckoutQrResult;
import dev.khmercraft.payment.service.PaymentApplicationService.SlidePaymentResult;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal payment intent creation: order-service during ABA_PAYWAY checkout, promotion-service
 * when a seller pays for a homepage slide (P10-T9).
 */
@Hidden
@RestController
public class InternalPaymentController {

    private final PaymentApplicationService paymentService;

    public InternalPaymentController(PaymentApplicationService paymentService) {
        this.paymentService = paymentService;
    }

    public record CreatePaymentIntentRequest(
            @NotNull UUID orderId,
            @NotBlank String orderNumber,
            @NotNull UUID buyerId,
            @NotNull @DecimalMin("0.01") BigDecimal amount) {
    }

    @PostMapping("/internal/payments")
    public CheckoutQrResult create(@Valid @RequestBody CreatePaymentIntentRequest request) {
        return paymentService.createInternalOrderPayment(
                request.orderId(), request.orderNumber(), request.buyerId(), request.amount());
    }

    public record CreateSlidePaymentRequest(
            @NotNull UUID slideId,
            @NotNull UUID sellerUserId,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @Size(max = 200) String title) {
    }

    @PostMapping("/internal/payments/slides")
    public SlidePaymentResult createSlidePayment(@Valid @RequestBody CreateSlidePaymentRequest request) {
        return paymentService.createSlidePayment(
                request.slideId(), request.sellerUserId(), request.amount(), request.title());
    }
}
