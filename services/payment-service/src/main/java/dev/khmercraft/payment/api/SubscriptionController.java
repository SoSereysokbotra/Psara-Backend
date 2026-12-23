package dev.khmercraft.payment.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payment.domain.SubscriptionPayment;
import dev.khmercraft.payment.domain.SubscriptionPaymentStatus;
import dev.khmercraft.payment.domain.SubscriptionPlan;
import dev.khmercraft.payment.service.SubscriptionService;
import dev.khmercraft.payment.service.SubscriptionService.PlanCatalogueEntry;
import dev.khmercraft.payment.service.SubscriptionService.StoreSubscriptionView;
import dev.khmercraft.payment.service.SubscriptionService.SubscriptionCheckoutResult;
import dev.khmercraft.payment.service.SubscriptionService.SubscriptionPaymentStatusView;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Subscriptions")
@RestController
@SecurityRequirement(name = "bearerAuth")
public class SubscriptionController {

    private static final int MAX_LIMIT = 50;

    private final SubscriptionService subscriptions;

    public SubscriptionController(SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    public record PlanCatalogueResponse(List<PlanCatalogueEntry> plans) {
        public PlanCatalogueResponse {
            plans = List.copyOf(plans);
        }
    }

    public record SubscriptionPlanRequest(
            @NotNull UUID storeId,
            @NotNull SubscriptionPlan plan) {
    }

    public record SubscriptionPaymentResponse(
            UUID id,
            UUID storeId,
            UUID userId,
            SubscriptionPlan plan,
            BigDecimal amount,
            String currency,
            SubscriptionPaymentStatus status,
            String tranId,
            Instant periodStart,
            Instant periodEnd,
            Instant paidAt,
            Instant createdAt) {

        static SubscriptionPaymentResponse from(SubscriptionPayment payment) {
            return new SubscriptionPaymentResponse(
                    payment.getId(),
                    payment.getStoreId(),
                    payment.getUserId(),
                    payment.getPlan(),
                    payment.getAmount(),
                    payment.getCurrency(),
                    payment.getStatus(),
                    payment.getTranId(),
                    payment.getPeriodStart(),
                    payment.getPeriodEnd(),
                    payment.getPaidAt(),
                    payment.getCreatedAt());
        }
    }

    public record SubscriptionPaymentListResponse(
            List<SubscriptionPaymentResponse> payments,
            long total,
            int page,
            int limit,
            int totalPages) {

        public SubscriptionPaymentListResponse {
            payments = List.copyOf(payments);
        }

        static SubscriptionPaymentListResponse from(PageResponse<SubscriptionPayment> page) {
            int totalPages = page.total() == 0 ? 0 : (int) ((page.total() + page.limit() - 1) / page.limit());
            return new SubscriptionPaymentListResponse(
                    page.items().stream().map(SubscriptionPaymentResponse::from).toList(),
                    page.total(),
                    page.page(),
                    page.limit(),
                    totalPages);
        }
    }

    @Operation(summary = "List active subscription plans and server prices")
    @GetMapping({"/api/subscriptions/plans", "/api/v1/subscriptions/plans"})
    public PlanCatalogueResponse plans() {
        return new PlanCatalogueResponse(subscriptions.listPlans());
    }

    @Operation(summary = "Start ABA PayWay checkout for a paid subscription plan", operationId = "checkout")
    @PostMapping("/api/subscriptions/checkout")
    public SubscriptionCheckoutResult checkout(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody SubscriptionPlanRequest request) {
        return subscriptions.checkout(caller, request.storeId(), request.plan());
    }

    @Operation(summary = "Start ABA PayWay checkout for a paid subscription plan", operationId = "subscriptionCheckoutV1")
    @PostMapping("/api/v1/subscriptions/checkout")
    public SubscriptionCheckoutResult checkoutV1(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody SubscriptionPlanRequest request) {
        return checkout(caller, request);
    }

    @Operation(summary = "Downgrade to STARTER; paid plans require checkout", operationId = "upgrade")
    @PostMapping("/api/subscriptions/upgrade")
    public StoreSubscriptionView upgrade(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody SubscriptionPlanRequest request) {
        return subscriptions.upgrade(caller, request.storeId(), request.plan());
    }

    @Operation(summary = "Downgrade to STARTER; paid plans require checkout", operationId = "upgradeV1")
    @PostMapping("/api/v1/subscriptions/upgrade")
    public StoreSubscriptionView upgradeV1(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody SubscriptionPlanRequest request) {
        return upgrade(caller, request);
    }

    @Operation(summary = "Poll and settle a subscription payment")
    @GetMapping({"/api/subscriptions/payments/{paymentId}/status", "/api/v1/subscriptions/payments/{paymentId}/status"})
    public SubscriptionPaymentStatusView paymentStatus(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID paymentId) {
        return subscriptions.getPaymentStatus(caller, paymentId);
    }

    @Operation(summary = "Get current subscription and read-time effectivePlan for a store")
    @GetMapping({"/api/subscriptions/{storeId}", "/api/v1/subscriptions/{storeId}"})
    public StoreSubscriptionView getSubscription(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId) {
        return subscriptions.getStoreSubscription(caller, storeId);
    }

    @Operation(summary = "List subscription billing history for a store")
    @GetMapping({"/api/subscriptions/{storeId}/payments", "/api/v1/subscriptions/{storeId}/payments"})
    public SubscriptionPaymentListResponse listStorePayments(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return SubscriptionPaymentListResponse.from(subscriptions.listStorePayments(caller, storeId, page, limit));
    }

    @Operation(summary = "Admin view of all subscription payments", operationId = "listAdminPayments")
    @GetMapping("/api/admin/subscription-payments")
    public SubscriptionPaymentListResponse listAdminPayments(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) SubscriptionPaymentStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        validatePagination(page, limit);
        return SubscriptionPaymentListResponse.from(subscriptions.listAdminPayments(caller, status, page, limit));
    }

    @Operation(summary = "Admin view of all subscription payments", operationId = "listAdminPaymentsV1")
    @GetMapping("/api/v1/admin/subscription-payments")
    public SubscriptionPaymentListResponse listAdminPaymentsV1(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) SubscriptionPaymentStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        return listAdminPayments(caller, status, page, limit);
    }

    private static void validatePagination(int page, int limit) {
        if (page < 1 || limit < 1 || limit > MAX_LIMIT) {
            throw new PlatformException(
                    ErrorCode.VALIDATION_ERROR,
                    "page must be >= 1 and limit must be between 1 and " + MAX_LIMIT);
        }
    }
}
