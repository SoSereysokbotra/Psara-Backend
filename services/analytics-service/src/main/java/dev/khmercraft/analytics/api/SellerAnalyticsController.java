package dev.khmercraft.analytics.api;

import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.service.SellerAnalyticsService;
import dev.khmercraft.analytics.service.SellerAnalyticsService.DayFigures;
import dev.khmercraft.analytics.service.SellerAnalyticsService.LegacyFigures;
import dev.khmercraft.analytics.service.SellerAnalyticsService.RangeFigures;
import dev.khmercraft.analytics.service.SellerAnalyticsService.TopProduct;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A store's analytics for its owner (P12-T9). The legacy path keeps the legacy shape (§20.7, Q-119); the v1 path takes
 * a date range (feature 55, §5.15). Another seller's store is {@code 404 STORE_NOT_FOUND} (ANA-4, A-7).
 */
@Tag(name = "Seller analytics")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerAnalyticsController {

    private final SellerAnalyticsService analytics;

    public SellerAnalyticsController(SellerAnalyticsService analytics) {
        this.analytics = analytics;
    }

    /** The legacy response: money as {@code "$x.xx"} text, as the legacy dashboard renders it. */
    public record LegacyAnalytics(String period, String totalSales, BigDecimal rawTotalSales, long ordersCount, String aov,
            long completedOrders, long cancelledOrders, Channels channels, List<LegacyTopProduct> topProducts,
            long uniqueCustomers) {

        static LegacyAnalytics of(LegacyFigures f) {
            return new LegacyAnalytics(f.period(), dollars(f.totalSales()), f.totalSales(), f.ordersCount(), dollars(f.aov()),
                    f.completedOrders(), f.cancelledOrders(),
                    new Channels(dollars(f.marketplaceSales()), dollars(f.posSales())),
                    f.topProducts().stream().map(p -> new LegacyTopProduct(p.name(), p.units(), p.revenue())).toList(),
                    f.uniqueCustomers());
        }
    }

    public record Channels(String marketplace, String pos) {
    }

    public record LegacyTopProduct(String name, long units, BigDecimal revenue) {
    }

    public record AnalyticsView(UUID storeId, LocalDate from, LocalDate to, DayView totals, List<DayView> series,
            List<TopProductView> topProducts) {

        static AnalyticsView of(RangeFigures f) {
            DateRange range = f.range();
            return new AnalyticsView(f.storeId(), range.from(), range.to(), DayView.of(f.totals()),
                    f.series().stream().map(DayView::of).toList(), f.topProducts().stream().map(TopProductView::of).toList());
        }
    }

    public record DayView(LocalDate day, long orders, long units, MoneyResponse gross, MoneyResponse refunded,
            MoneyResponse net) {

        static DayView of(DayFigures d) {
            return new DayView(d.day(), d.orders(), d.units(), MoneyResponse.usd(d.gross()), MoneyResponse.usd(d.refunded()),
                    MoneyResponse.usd(d.net()));
        }
    }

    public record TopProductView(UUID productId, String name, long units, MoneyResponse revenue) {

        static TopProductView of(TopProduct p) {
            return new TopProductView(p.productId(), p.name(), p.units(), MoneyResponse.usd(p.revenue()));
        }
    }

    @Operation(summary = "A store's analytics (legacy)", description = "period=today|7d|30d|all, 30d by default; any other "
            + "value counts all orders. Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping("/api/sellers/my-stores/{storeId}/analytics")
    public LegacyAnalytics legacy(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String period) {
        return LegacyAnalytics.of(analytics.legacy(caller.id(), storeId, period));
    }

    @Operation(summary = "A store's analytics", description = "from and to are market days (YYYY-MM-DD, Asia/Phnom_Penh); "
            + "the last 30 days by default, at most 366. Cancelled and voided orders are left out. Errors: 404 "
            + "STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping("/api/v1/sellers/my-stores/{storeId}/analytics")
    public AnalyticsView range(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        return AnalyticsView.of(analytics.range(caller.id(), storeId, from, to));
    }

    static String dollars(BigDecimal amount) {
        return "$" + amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
