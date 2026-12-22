package dev.khmercraft.admin.api;

import dev.khmercraft.admin.domain.AdminViews.Overview;
import dev.khmercraft.admin.domain.AdminViews.SellerPage;
import dev.khmercraft.admin.service.AdminOverviewService;
import dev.khmercraft.admin.service.AdminSellersService;
import dev.khmercraft.admin.service.AdminSellersService.SellerQuery;
import dev.khmercraft.common.api.MoneyResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin overview and sellers list (§20.13, P12-T12). The legacy paths answer money as a plain number; the
 * {@code /api/v1} aliases answer it as {@code MoneyResponse} (C-9). ADMIN only.
 */
@Tag(name = "Admin")
@RestController
public class AdminController {

    private final AdminOverviewService overviews;
    private final AdminSellersService sellers;

    public AdminController(AdminOverviewService overviews, AdminSellersService sellers) {
        this.overviews = overviews;
        this.sellers = sellers;
    }

    @Operation(summary = "Marketplace overview", description = "Accounts, stores, billing, subscription revenue, "
            + "requests waiting for review and a six-month series. Kept 60 s; a service that does not answer leaves "
            + "its fields null and is named in degraded.")
    @GetMapping("/api/admin/overview")
    public Overview<BigDecimal> overview() {
        return overviews.overview();
    }

    @Operation(summary = "Marketplace overview (v1)", description = "As the legacy path; money as MoneyResponse.")
    @GetMapping("/api/v1/admin/overview")
    public Overview<MoneyResponse> overviewV1() {
        return overviews.overview().map(MoneyResponse::usd);
    }

    @Operation(summary = "Sellers with metrics", description = "One row per store, newest first: owner, billing, "
            + "payment history and product count. billing = all|paying|expiring|lapsed|free (anything else is all); "
            + "q matches store name, slug, or the owner's name or email; storeIds limits the page to those stores; "
            + "page from 1, limit 1 to 100 (default 20).")
    @GetMapping("/api/admin/sellers")
    public SellerPage<BigDecimal> sellers(@RequestParam(required = false) String billing,
            @RequestParam(required = false) String q, @RequestParam(required = false) String storeIds,
            @RequestParam(required = false) String page, @RequestParam(required = false) String limit) {
        return sellers.list(new SellerQuery(billing, q, storeIds, page, limit));
    }

    @Operation(summary = "Sellers with metrics (v1)", description = "As the legacy path; money as MoneyResponse.")
    @GetMapping("/api/v1/admin/sellers")
    public SellerPage<MoneyResponse> sellersV1(@RequestParam(required = false) String billing,
            @RequestParam(required = false) String q, @RequestParam(required = false) String storeIds,
            @RequestParam(required = false) String page, @RequestParam(required = false) String limit) {
        return sellers.list(new SellerQuery(billing, q, storeIds, page, limit)).map(MoneyResponse::usd);
    }
}
