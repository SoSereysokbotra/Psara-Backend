package dev.khmercraft.payment.api;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payment.service.AdminPaymentQueries;
import dev.khmercraft.payment.service.AdminPaymentQueries.StorePayments;
import dev.khmercraft.payment.service.AdminPaymentQueries.SubscriptionStats;
import dev.khmercraft.payment.service.PlanPriceService;
import io.swagger.v3.oas.annotations.Hidden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Subscription figures for admin-service's overview and sellers list, and the plan prices of its settings (P12-T12,
 * Q-125). Service token only (ADR-0025); not in the exported OpenAPI document.
 */
@Hidden
@RestController
public class InternalAdminPaymentController {

    private final AdminPaymentQueries queries;
    private final PlanPriceService planPrices;

    public InternalAdminPaymentController(AdminPaymentQueries queries, PlanPriceService planPrices) {
        this.queries = queries;
        this.planPrices = planPrices;
    }

    public record StoreIds(List<UUID> storeIds) {
    }

    /** The stores' payments, and the plan prices the caller needs to show each store's monthly price. */
    public record StoresPayments(List<StorePayments> stores, Map<String, BigDecimal> prices) {
    }

    /** Plan name to monthly amount. */
    public record PlanPrices(Map<String, BigDecimal> planPrices) {
    }

    /** An admin's price change; the admin's IP and user agent arrive as {@code X-Forwarded-For} and {@code User-Agent}. */
    public record PlanPricesUpdate(UUID actorUserId, Map<String, BigDecimal> planPrices) {
    }

    @GetMapping("/internal/admin/subscription-stats")
    public SubscriptionStats stats(@RequestParam Instant since, @RequestParam Instant seriesFrom) {
        return queries.stats(since, seriesFrom);
    }

    @PostMapping("/internal/admin/subscription-stats/by-store")
    public StoresPayments byStore(@RequestBody StoreIds request) {
        return new StoresPayments(queries.byStore(request.storeIds()), queries.prices());
    }

    @GetMapping("/internal/admin/plan-prices")
    public PlanPrices planPrices() {
        return new PlanPrices(planPrices.view());
    }

    @PutMapping("/internal/admin/plan-prices")
    public PlanPrices updatePlanPrices(@RequestBody PlanPricesUpdate request) {
        if (request.actorUserId() == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed",
                    Map.of("actorUserId", "is required"));
        }
        return new PlanPrices(planPrices.update(request.actorUserId(), request.planPrices()));
    }
}
