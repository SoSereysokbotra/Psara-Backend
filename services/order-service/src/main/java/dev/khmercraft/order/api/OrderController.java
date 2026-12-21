package dev.khmercraft.order.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.service.IdempotencyStore;
import dev.khmercraft.order.service.IdempotencyStore.StoredResponse;
import dev.khmercraft.order.service.OrderCheckoutService;
import dev.khmercraft.order.service.OrderCheckoutService.CheckoutCommand;
import dev.khmercraft.order.service.OrderCheckoutService.CheckoutItem;
import dev.khmercraft.order.service.OrderCheckoutService.DeliveryInput;
import dev.khmercraft.order.service.OrderLifecycleService;
import dev.khmercraft.order.service.OrderView;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Orders")
@RestController
@SecurityRequirement(name = "bearerAuth")
public class OrderController {

    private static final int MAX_IDEMPOTENCY_KEY = 200;
    private static final int MAX_LIMIT = 50;

    private final OrderCheckoutService checkoutService;
    private final OrderLifecycleService lifecycleService;
    private final IdempotencyStore idempotencyStore;
    private final ObjectMapper objectMapper;

    public OrderController(
            OrderCheckoutService checkoutService,
            OrderLifecycleService lifecycleService,
            IdempotencyStore idempotencyStore,
            ObjectMapper objectMapper) {
        this.checkoutService = checkoutService;
        this.lifecycleService = lifecycleService;
        this.idempotencyStore = idempotencyStore;
        this.objectMapper = objectMapper;
    }

    @Operation(summary = "Create an order (checkout saga)")
    @PostMapping("/api/orders")
    public ResponseEntity<String> create(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        return handleCreate(caller, "/api/orders", idempotencyKey, request, OrderResponse::from);
    }

    @Operation(
            summary = "List the caller's orders",
            description = "Newest first. Q-04: the status filter is applied, unlike the legacy query.")
    @GetMapping("/api/orders/my-orders")
    public OrderListResponse listMine(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return OrderListResponse.from(lifecycleService.listBuyerOrders(caller.id(), status, page, limit));
    }

    @Operation(summary = "List orders containing the seller's items")
    @GetMapping("/api/orders/seller")
    public OrderListResponse listSeller(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return OrderListResponse.from(lifecycleService.listSellerOrders(caller, status, page, limit));
    }

    @Operation(summary = "List orders for one store owned by the caller")
    @GetMapping("/api/sellers/my-stores/{storeId}/orders")
    public OrderListResponse listStoreOrders(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String dateRange,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return OrderListResponse.from(
                lifecycleService.listStoreOrders(caller, storeId, status, search, dateRange, page, limit));
    }

    @Operation(summary = "List distinct customers for one store owned by the caller")
    @GetMapping("/api/sellers/my-stores/{storeId}/customers")
    public SellerCustomerListResponse listStoreCustomers(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return SellerCustomerListResponse.from(
                lifecycleService.listStoreCustomers(caller, storeId, search, page, limit));
    }

    @Operation(summary = "Get a customer's summary and orders for one store owned by the caller")
    @GetMapping("/api/sellers/my-stores/{storeId}/customers/{customerId}")
    public SellerCustomerDetailResponse getStoreCustomer(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @PathVariable UUID customerId) {
        return SellerCustomerDetailResponse.from(
                lifecycleService.getStoreCustomerDetail(caller, storeId, customerId));
    }

    @Operation(summary = "Admin order listing (read-only cross-store monitoring)")
    @GetMapping("/api/admin/orders")
    public OrderListResponse listAdmin(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) UUID storeId,
            @RequestParam(required = false) UUID buyerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return OrderListResponse.from(
                lifecycleService.listAdminOrders(caller, status, storeId, buyerId, from, to, page, limit));
    }

    @Operation(summary = "Get one order by id or order number (404 when not visible)")
    @GetMapping("/api/orders/{idOrNumber}")
    public OrderResponse get(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String idOrNumber) {
        return OrderResponse.from(lifecycleService.getOrder(caller, idOrNumber));
    }

    @Operation(summary = "Transition an order's status by id or order number")
    @PatchMapping("/api/orders/{id}/status")
    public OrderResponse transitionStatus(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String id,
            @Valid @RequestBody TransitionOrderRequest request) {
        return OrderResponse.from(
                lifecycleService.transitionStatus(caller, id, request.status(), request.note()));
    }

    <T> ResponseEntity<String> handleCreate(
            CurrentUser caller,
            String path,
            String idempotencyKey,
            CreateOrderRequest request,
            Function<OrderView, T> mapper) {
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        String requestHash = normalizedKey == null ? null : hashRequest(path, request);

        if (normalizedKey != null) {
            Optional<StoredResponse> existing = idempotencyStore.find(caller.id(), normalizedKey, requestHash);
            if (existing.isPresent()) {
                return ResponseEntity.status(existing.get().statusCode())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(existing.get().bodyJson());
            }
        }

        List<CheckoutItem> items = request.items() == null
                ? List.of()
                : request.items().stream()
                        .map(item -> new CheckoutItem(item.productId(), item.quantity()))
                        .toList();
        DeliveryInput delivery = new DeliveryInput(
                request.deliveryInfo().fullName(),
                request.deliveryInfo().phone(),
                request.deliveryInfo().province(),
                request.deliveryInfo().city(),
                request.deliveryInfo().address(),
                request.deliveryInfo().note());

        OrderView view = checkoutService.checkout(new CheckoutCommand(
                caller.id(), items, delivery, request.paymentMethod(), request.channel()));

        String bodyJson = writeJson(mapper.apply(view));
        if (normalizedKey != null) {
            idempotencyStore.save(
                    caller.id(), normalizedKey, "POST " + path, requestHash, HttpStatus.CREATED.value(), bodyJson);
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .contentType(MediaType.APPLICATION_JSON)
                .body(bodyJson);
    }

    static void validatePagination(int page, int limit) {
        if (page < 1 || limit < 1 || limit > MAX_LIMIT) {
            throw new PlatformException(
                    ErrorCode.VALIDATION_ERROR,
                    "page must be >= 1 and limit must be between 1 and " + MAX_LIMIT);
        }
    }

    private static String normalizeIdempotencyKey(String key) {
        if (key == null) {
            return null;
        }
        String trimmed = key.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_IDEMPOTENCY_KEY) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Idempotency-Key must be 1-200 characters");
        }
        return trimmed;
    }

    private String hashRequest(String path, CreateOrderRequest request) {
        return IdempotencyStore.sha256Hex("POST|" + path + "|" + writeJson(request));
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize JSON", exception);
        }
    }
}
