package dev.khmercraft.pos.api;

import static dev.khmercraft.pos.api.PosRegisterController.LEGACY;
import static dev.khmercraft.pos.api.PosRegisterController.V1;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.pos.api.PosRequests.RefundRequest;
import dev.khmercraft.pos.api.PosRequests.SaleRequest;
import dev.khmercraft.pos.api.PosRequests.VoidRequest;
import dev.khmercraft.pos.api.PosViews.OrderPageView;
import dev.khmercraft.pos.api.PosViews.RefundView;
import dev.khmercraft.pos.api.PosViews.ReportView;
import dev.khmercraft.pos.api.PosViews.SaleView;
import dev.khmercraft.pos.api.PosViews.VoidView;
import dev.khmercraft.pos.service.RefundService;
import dev.khmercraft.pos.service.ReportService;
import dev.khmercraft.pos.service.SaleService;
import dev.khmercraft.pos.service.SaleService.SaleQuery;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * POS sales, refunds, voids and the report (§20.10). Sales are numbered {@code KC-POS-…} (BR-07) and are not
 * marketplace orders, so they never reach settlement (BR-22).
 */
@Tag(name = "POS sales")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class PosOrderController {

    private static final String SALE = "Prices come from catalog. A cash sale takes stock and is paid at once; a KHQR sale "
            + "is PENDING and takes stock only when paid (POS-4): without paymentTranId it answers the khqr to show. "
            + "Errors: 400 CART_EMPTY, 400 INVALID_AMOUNT, 404 STORE_NOT_FOUND, 404 NOT_FOUND (no open shift or KHQR), "
            + "404 PRODUCT_NOT_FOUND, 409 INSUFFICIENT_STOCK, 409 PRODUCT_UNAVAILABLE, 409 KHQR_EXPIRED, "
            + "409 KHQR_NOT_SET_UP, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE, 503 PAYMENT_UNAVAILABLE.";
    private static final String ORDERS = "Newest first; limit defaults to 30. status is PENDING, DELIVERED or CANCELLED. "
            + "Errors: 404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    private static final String REFUND = "One refund per sale (POS-5); the amount is the returned goods' share of what was "
            + "paid. Needs an open shift. Errors: 400 ORDER_VOIDED, 400 REFUND_LIMIT_EXCEEDED, 400 INVALID_AMOUNT, "
            + "404 STORE_NOT_FOUND, 404 NOT_FOUND, 409 ALREADY_REFUNDED, 409 ILLEGAL_TRANSITION (not paid), "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    private static final String REFUNDS = "The 50 latest. Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.";
    private static final String REPORT = "Paid, not voided sales and completed refunds in [startDate, endDate]; a plain "
            + "date is that whole day in Phnom Penh. Errors: 404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, "
            + "503 UPSTREAM_UNAVAILABLE.";

    private final SaleService sales;
    private final RefundService refunds;
    private final ReportService reports;

    public PosOrderController(SaleService sales, RefundService refunds, ReportService reports) {
        this.sales = sales;
        this.refunds = refunds;
        this.reports = reports;
    }

    @Operation(summary = "Ring up a sale", description = SALE)
    @PostMapping(LEGACY + "/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public SaleView<BigDecimal> create(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody SaleRequest request) {
        return PosViews.LEGACY.sale(sales.create(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Ring up a sale (v1 money)", description = SALE)
    @PostMapping(V1 + "/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public SaleView<MoneyResponse> createV1(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody SaleRequest request) {
        return PosViews.V1.sale(sales.create(caller, storeId, request.toInput()));
    }

    @Operation(summary = "A store's POS sales", description = ORDERS)
    @GetMapping(LEGACY + "/orders")
    public OrderPageView<BigDecimal> list(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String search, @RequestParam(required = false) String status,
            @RequestParam(required = false) String shiftId, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return PosViews.LEGACY.orders(sales.list(caller, storeId, new SaleQuery(search, status, shiftId, page, limit)));
    }

    @Operation(summary = "A store's POS sales (v1 money)", description = ORDERS)
    @GetMapping(V1 + "/orders")
    public OrderPageView<MoneyResponse> listV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String search, @RequestParam(required = false) String status,
            @RequestParam(required = false) String shiftId, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return PosViews.V1.orders(sales.list(caller, storeId, new SaleQuery(search, status, shiftId, page, limit)));
    }

    @Operation(summary = "Refund a sale", description = REFUND)
    @PostMapping(LEGACY + "/orders/{orderId}/refund")
    @ResponseStatus(HttpStatus.CREATED)
    public RefundView<BigDecimal> refund(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable UUID orderId, @RequestBody RefundRequest request) {
        return PosViews.LEGACY.refund(refunds.refund(caller, storeId, orderId, request.toInput()));
    }

    @Operation(summary = "Refund a sale (v1 money)", description = REFUND)
    @PostMapping(V1 + "/orders/{orderId}/refund")
    @ResponseStatus(HttpStatus.CREATED)
    public RefundView<MoneyResponse> refundV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable UUID orderId, @RequestBody RefundRequest request) {
        return PosViews.V1.refund(refunds.refund(caller, storeId, orderId, request.toInput()));
    }

    @Operation(summary = "Void a sale", description = "An unpaid KHQR sale, or a cash sale while its shift is open; "
            + "totals and stock are given back. Voiding again answers the voided sale. Errors: 400 ORDER_REFUNDED, "
            + "404 STORE_NOT_FOUND, 404 NOT_FOUND, 409 VOID_NOT_ALLOWED, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping({LEGACY + "/orders/{orderId}/void", V1 + "/orders/{orderId}/void"})
    public VoidView voidSale(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable UUID orderId, @RequestBody(required = false) VoidRequest request) {
        return VoidView.of(sales.voidSale(caller, storeId, orderId, request == null ? null : request.reason()));
    }

    @Operation(summary = "A store's refunds", description = REFUNDS)
    @GetMapping(LEGACY + "/refunds")
    public List<RefundView<BigDecimal>> refunds(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return PosViews.LEGACY.refunds(refunds.list(caller, storeId));
    }

    @Operation(summary = "A store's refunds (v1 money)", description = REFUNDS)
    @GetMapping(V1 + "/refunds")
    public List<RefundView<MoneyResponse>> refundsV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return PosViews.V1.refunds(refunds.list(caller, storeId));
    }

    @Operation(summary = "Sales and cash report", description = REPORT)
    @GetMapping(LEGACY + "/reports")
    public ReportView<BigDecimal> report(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String startDate, @RequestParam(required = false) String endDate) {
        return PosViews.LEGACY.report(reports.report(caller, storeId, startDate, endDate));
    }

    @Operation(summary = "Sales and cash report (v1 money)", description = REPORT)
    @GetMapping(V1 + "/reports")
    public ReportView<MoneyResponse> reportV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String startDate, @RequestParam(required = false) String endDate) {
        return PosViews.V1.report(reports.report(caller, storeId, startDate, endDate));
    }
}
