package dev.khmercraft.payment.api;

import dev.khmercraft.payment.domain.PosKhqrTransaction;
import dev.khmercraft.payment.service.PaymentApplicationService;
import dev.khmercraft.payment.service.PaymentApplicationService.CheckoutQrResult;
import dev.khmercraft.payment.service.PaymentApplicationService.SlidePaymentResult;
import dev.khmercraft.payment.service.PosKhqrService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal payment intent creation: order-service during ABA_PAYWAY checkout, promotion-service
 * when a seller pays for a homepage slide (P10-T9).
 */
@Hidden
@RestController
public class InternalPaymentController {

    private final PaymentApplicationService paymentService;
    private final PosKhqrService posKhqrService;

    public InternalPaymentController(PaymentApplicationService paymentService, PosKhqrService posKhqrService) {
        this.paymentService = paymentService;
        this.posKhqrService = posKhqrService;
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

    public record CreatePosKhqrRequest(
            @NotNull UUID storeId,
            @NotBlank @Pattern(regexp = "BAKONG|PAYWAY") String mode,
            @Size(max = 40) String tranId,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @Size(max = 2000) String qrString,
            Instant expiresAt,
            @Size(max = 200) String label,
            @Size(max = 100) String customerName,
            @Size(max = 30) String customerPhone) {
    }

    public record ConfirmPosKhqrRequest(@NotNull UUID storeId, @NotBlank @Pattern(regexp = "MANUAL|SIMULATED") String source) {
    }

    /** A POS KHQR as pos-service sees it (P11-T10): never a QR image (A-15). */
    public record PosKhqrView(
            String tranId, String mode, BigDecimal amount, String currency, String qrString, String deeplink,
            Instant expiresAt, String status, Instant paidAt) {

        static PosKhqrView of(PosKhqrTransaction t) {
            return new PosKhqrView(t.getTranId(), t.getMode(), t.getAmount(), t.getCurrency(), t.getQrString(),
                    t.getDeeplink(), t.getExpiresAt(), t.getStatus(), t.getPaidAt());
        }
    }

    @PostMapping("/internal/payments/pos-khqr")
    public PosKhqrView createPosKhqr(@Valid @RequestBody CreatePosKhqrRequest request) {
        return PosKhqrView.of(posKhqrService.create(new PosKhqrService.NewKhqr(request.storeId(), request.mode(),
                request.tranId(), request.amount(), request.qrString(), request.expiresAt(), request.label(),
                request.customerName(), request.customerPhone())));
    }

    @GetMapping("/internal/payments/pos-khqr/{tranId}")
    public PosKhqrView findPosKhqr(@PathVariable String tranId, @RequestParam UUID storeId) {
        return PosKhqrView.of(posKhqrService.find(storeId, tranId));
    }

    @PostMapping("/internal/payments/pos-khqr/{tranId}/confirm")
    public PosKhqrView confirmPosKhqr(@PathVariable String tranId, @Valid @RequestBody ConfirmPosKhqrRequest request) {
        return PosKhqrView.of(posKhqrService.confirm(request.storeId(), tranId, request.source()));
    }
}
