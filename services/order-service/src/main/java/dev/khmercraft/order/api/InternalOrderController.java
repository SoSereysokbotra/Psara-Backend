package dev.khmercraft.order.api;

import dev.khmercraft.order.service.OrderLifecycleService;
import dev.khmercraft.order.service.OrderLifecycleService.OpenOrdersResult;
import io.swagger.v3.oas.annotations.Hidden;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Internal endpoints for payment, payout, review, and catalog services (§20.4, BR-57). */
@Hidden
@RestController
public class InternalOrderController {

    private final OrderLifecycleService lifecycleService;

    public InternalOrderController(OrderLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    public record MarkPaidRequest(String paymentTranId) {
    }

    public record RefundRequest(BigDecimal amount) {
    }

    @GetMapping("/internal/orders/{id}")
    public InternalOrderResponse get(@PathVariable UUID id) {
        return InternalOrderResponse.from(lifecycleService.getInternalOrder(id));
    }

    @PostMapping("/internal/orders/{id}/mark-paid")
    public OrderResponse markPaid(
            @PathVariable UUID id,
            @RequestBody(required = false) MarkPaidRequest request) {
        String tranId = request != null ? request.paymentTranId() : null;
        return OrderResponse.from(lifecycleService.markPaid(id, tranId));
    }

    @PostMapping("/internal/orders/{id}/refund")
    public OrderResponse refund(
            @PathVariable UUID id,
            @RequestBody(required = false) RefundRequest request) {
        BigDecimal amount = request != null ? request.amount() : null;
        return OrderResponse.from(lifecycleService.markRefunded(id, amount));
    }

    @GetMapping("/internal/orders/open-for-product/{productId}")
    public OpenOrdersResult openForProduct(@PathVariable UUID productId) {
        return lifecycleService.openForProduct(productId);
    }
}
