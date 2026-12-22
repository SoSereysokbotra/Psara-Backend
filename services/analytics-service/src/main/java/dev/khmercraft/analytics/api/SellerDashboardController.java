package dev.khmercraft.analytics.api;

import dev.khmercraft.analytics.service.SellerDashboardService;
import dev.khmercraft.analytics.service.SellerDashboardService.Dashboard;
import dev.khmercraft.analytics.service.SellerDashboardService.LowStock;
import dev.khmercraft.analytics.service.SellerDashboardService.RecentOrder;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The seller dashboard (§20.16): money is a plain number on the legacy path and a money object on v1 (C-9). A figure
 * that could not be read is null and named in {@code degraded}.
 */
@Tag(name = "Seller dashboard")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerDashboardController {

    private static final String DESCRIPTION = "The caller's store: sales today and over 30 days (cancelled and voided "
            + "orders left out), orders by status over 30 days, low-stock products, the 5 newest orders. Cached 30 s per "
            + "store. balance is null and listed in degraded until payout-service offers it. Errors: 404 STORE_NOT_FOUND.";

    private final SellerDashboardService dashboards;

    public SellerDashboardController(SellerDashboardService dashboards) {
        this.dashboards = dashboards;
    }

    public record LegacyDashboard(UUID storeId, BigDecimal salesToday, BigDecimal sales30d, Map<String, Long> ordersByStatus,
            List<LowStock> lowStock, List<LegacyRecentOrder> recentOrders, BigDecimal balance, List<String> degraded) {
    }

    public record LegacyRecentOrder(UUID orderId, String orderNumber, String status, String channel, BigDecimal total,
            @LegacyTimestamp Instant orderedAt) {
    }

    public record DashboardView(UUID storeId, MoneyResponse salesToday, MoneyResponse sales30d,
            Map<String, Long> ordersByStatus, List<LowStock> lowStock, List<RecentOrderView> recentOrders,
            MoneyResponse balance, List<String> degraded) {
    }

    public record RecentOrderView(UUID orderId, String orderNumber, String status, String channel, MoneyResponse total,
            Instant orderedAt) {
    }

    @Operation(summary = "Seller dashboard (legacy)", description = DESCRIPTION)
    @GetMapping("/api/seller/dashboard")
    public LegacyDashboard legacy(@Parameter(hidden = true) CurrentUser caller) {
        Dashboard d = dashboards.dashboard(caller.id());
        return new LegacyDashboard(d.storeId(), d.salesToday(), d.sales30d(), d.ordersByStatus(), d.lowStock(),
                d.recentOrders().stream().map(SellerDashboardController::legacyOrder).toList(), d.balance(), d.degraded());
    }

    @Operation(summary = "Seller dashboard", description = DESCRIPTION)
    @GetMapping("/api/v1/seller/dashboard")
    public DashboardView v1(@Parameter(hidden = true) CurrentUser caller) {
        Dashboard d = dashboards.dashboard(caller.id());
        return new DashboardView(d.storeId(), MoneyResponse.usd(d.salesToday()), MoneyResponse.usd(d.sales30d()),
                d.ordersByStatus(), d.lowStock(), d.recentOrders().stream().map(SellerDashboardController::order).toList(),
                d.balance() == null ? null : MoneyResponse.usd(d.balance()), d.degraded());
    }

    private static LegacyRecentOrder legacyOrder(RecentOrder o) {
        return new LegacyRecentOrder(o.orderId(), o.orderNumber(), o.status(), o.channel(), o.total(), o.orderedAt());
    }

    private static RecentOrderView order(RecentOrder o) {
        return new RecentOrderView(o.orderId(), o.orderNumber(), o.status(), o.channel(), MoneyResponse.usd(o.total()),
                o.orderedAt());
    }
}
