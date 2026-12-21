package dev.khmercraft.order.api;

import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.service.OrderLifecycleService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Orders v1")
@RestController
@SecurityRequirement(name = "bearerAuth")
public class V1OrderController {

    private final OrderController delegate;
    private final OrderLifecycleService lifecycleService;

    public V1OrderController(OrderController delegate, OrderLifecycleService lifecycleService) {
        this.delegate = delegate;
        this.lifecycleService = lifecycleService;
    }

    @Operation(summary = "Create an order (v1 money envelope)")
    @PostMapping("/api/v1/orders")
    public ResponseEntity<String> create(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        return delegate.handleCreate(caller, "/api/v1/orders", idempotencyKey, request, V1OrderResponse::from);
    }

    @Operation(
            summary = "List the caller's orders (v1 money envelope)",
            description = "Newest first. Q-04: the status filter is applied, unlike the legacy query.")
    @GetMapping("/api/v1/orders/my-orders")
    public V1OrderListResponse listMine(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        OrderController.validatePagination(page, limit);
        return V1OrderListResponse.from(lifecycleService.listBuyerOrders(caller.id(), status, page, limit));
    }

    @Operation(summary = "List seller orders (v1 money envelope)")
    @GetMapping("/api/v1/orders/seller")
    public V1OrderListResponse listSeller(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        OrderController.validatePagination(page, limit);
        return V1OrderListResponse.from(lifecycleService.listSellerOrders(caller, status, page, limit));
    }

    @Operation(summary = "List orders for one store owned by the caller (v1 money envelope)")
    @GetMapping("/api/v1/sellers/my-stores/{storeId}/orders")
    public V1OrderListResponse listStoreOrders(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String dateRange,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        OrderController.validatePagination(page, limit);
        return V1OrderListResponse.from(
                lifecycleService.listStoreOrders(caller, storeId, status, search, dateRange, page, limit));
    }

    @Operation(summary = "List store customers (v1 money envelope)")
    @GetMapping("/api/v1/sellers/my-stores/{storeId}/customers")
    public V1SellerCustomerListResponse listStoreCustomers(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        OrderController.validatePagination(page, limit);
        return V1SellerCustomerListResponse.from(
                lifecycleService.listStoreCustomers(caller, storeId, search, page, limit));
    }

    @Operation(summary = "Get store customer detail (v1 money envelope)")
    @GetMapping("/api/v1/sellers/my-stores/{storeId}/customers/{customerId}")
    public V1SellerCustomerDetailResponse getStoreCustomer(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @PathVariable UUID customerId) {
        return V1SellerCustomerDetailResponse.from(
                lifecycleService.getStoreCustomerDetail(caller, storeId, customerId));
    }

    @Operation(summary = "Admin order listing (v1 money envelope)")
    @GetMapping("/api/v1/admin/orders")
    public V1OrderListResponse listAdmin(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) UUID storeId,
            @RequestParam(required = false) UUID buyerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        OrderController.validatePagination(page, limit);
        return V1OrderListResponse.from(
                lifecycleService.listAdminOrders(caller, status, storeId, buyerId, from, to, page, limit));
    }

    @Operation(summary = "Get one order by id or order number (v1 money envelope)")
    @GetMapping("/api/v1/orders/{idOrNumber}")
    public V1OrderResponse get(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String idOrNumber) {
        return V1OrderResponse.from(lifecycleService.getOrder(caller, idOrNumber));
    }

    @Operation(summary = "Transition an order's status by id or order number (v1 money envelope)")
    @PatchMapping("/api/v1/orders/{id}/status")
    public V1OrderResponse transitionStatus(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String id,
            @Valid @RequestBody TransitionOrderRequest request) {
        return V1OrderResponse.from(
                lifecycleService.transitionStatus(caller, id, request.status(), request.note()));
    }
}
