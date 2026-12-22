package dev.khmercraft.payment.api;

import dev.khmercraft.payment.service.AdminPaymentQueries;
import dev.khmercraft.payment.service.AdminPaymentQueries.StorePayments;
import dev.khmercraft.payment.service.AdminPaymentQueries.SubscriptionStats;
import io.swagger.v3.oas.annotations.Hidden;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Subscription figures for admin-service's overview and sellers list (P12-T12). Service token only (ADR-0025); not
 * in the exported OpenAPI document.
 */
@Hidden
@RestController
public class InternalAdminPaymentController {

    private final AdminPaymentQueries queries;

    public InternalAdminPaymentController(AdminPaymentQueries queries) {
        this.queries = queries;
    }

    public record StoreIds(List<UUID> storeIds) {
    }

    /** The stores' payments, and the plan prices the caller needs to show each store's monthly price. */
    public record StoresPayments(List<StorePayments> stores, Map<String, BigDecimal> prices) {
    }

    @GetMapping("/internal/admin/subscription-stats")
    public SubscriptionStats stats(@RequestParam Instant since, @RequestParam Instant seriesFrom) {
        return queries.stats(since, seriesFrom);
    }

    @PostMapping("/internal/admin/subscription-stats/by-store")
    public StoresPayments byStore(@RequestBody StoreIds request) {
        return new StoresPayments(queries.byStore(request.storeIds()), queries.prices());
    }
}
