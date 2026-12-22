package dev.khmercraft.payout.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.payout.api.PayoutRequests.CancelRequest;
import dev.khmercraft.payout.api.PayoutRequests.CreatePayoutRequest;
import dev.khmercraft.payout.api.PayoutRequests.PaidRequest;
import dev.khmercraft.payout.api.PayoutRequests.ReviewRequest;
import dev.khmercraft.payout.api.PayoutRequests.RunDueRequest;
import dev.khmercraft.payout.api.PayoutRequests.SettingsRequest;
import dev.khmercraft.payout.api.PayoutViews.AccountListItem;
import dev.khmercraft.payout.api.PayoutViews.AccountView;
import dev.khmercraft.payout.api.PayoutViews.BalancesView;
import dev.khmercraft.payout.api.PayoutViews.PayoutListView;
import dev.khmercraft.payout.api.PayoutViews.PayoutView;
import dev.khmercraft.payout.api.PayoutViews.RunDueView;
import dev.khmercraft.payout.api.PayoutViews.SettingsView;
import dev.khmercraft.payout.service.AccountService;
import dev.khmercraft.payout.service.PayoutService;
import dev.khmercraft.payout.service.PayoutService.PaidInput;
import dev.khmercraft.payout.service.SettingsService;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Admin payouts (§20.12): balances, settings, account verification and the payout lifecycle. ADMIN only. */
@Tag(name = "Admin payouts")
@SecurityRequirement(name = "bearerAuth")
@RequireRole("ADMIN")
@RestController
public class AdminPayoutController {

    private static final String LEGACY = "/api/payouts/admin";
    private static final String V1 = "/api/v1/payouts/admin";

    private final SettingsService settings;
    private final PayoutService payouts;
    private final AccountService accounts;

    public AdminPayoutController(SettingsService settings, PayoutService payouts, AccountService accounts) {
        this.settings = settings;
        this.payouts = payouts;
        this.accounts = accounts;
    }

    @Operation(summary = "Per-store balances", description = "Derived from the ledger on every call. Without limit the "
            + "whole list is returned, as legacy did. Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @GetMapping(LEGACY + "/balances")
    public BalancesView<BigDecimal> balances(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer limit) {
        return PayoutViews.LEGACY.balances(payouts.balances(page, limit));
    }

    @Operation(summary = "Per-store balances (v1 money)", description = "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @GetMapping(V1 + "/balances")
    public BalancesView<MoneyResponse> balancesV1(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer limit) {
        return PayoutViews.V1.balances(payouts.balances(page, limit));
    }

    @Operation(summary = "Update payout settings", description = "Partial update, audited. Unpaid lines are re-settled "
            + "at the new rate and hold window; existing payouts never change (BR-28). Errors: 403 FORBIDDEN, "
            + "422 VALIDATION_ERROR.")
    @PutMapping(LEGACY + "/settings")
    public SettingsView<BigDecimal> updateSettings(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody SettingsRequest request) {
        return PayoutViews.LEGACY.settings(settings.update(admin, request.toUpdate()));
    }

    @Operation(summary = "Update payout settings (v1 money)", description = "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @PutMapping(V1 + "/settings")
    public SettingsView<MoneyResponse> updateSettingsV1(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody SettingsRequest request) {
        return PayoutViews.V1.settings(settings.update(admin, request.toUpdate()));
    }

    @Operation(summary = "Payout accounts queue", description = "status is ALL, PENDING_VERIFICATION, VERIFIED or "
            + "REJECTED. Account numbers are masked. Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @GetMapping({LEGACY + "/accounts", V1 + "/accounts"})
    public List<AccountListItem> accounts(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return accounts.list(status, page, limit).stream().map(AccountListItem::from).toList();
    }

    @Operation(summary = "Verify or reject a payout account", description = "A rejection needs a reason. Errors: "
            + "403 FORBIDDEN, 404 NOT_FOUND, 422 VALIDATION_ERROR.")
    @PatchMapping({LEGACY + "/accounts/{accountId}", V1 + "/accounts/{accountId}"})
    public AccountView reviewAccount(
            @Parameter(hidden = true) CurrentUser admin,
            @PathVariable UUID accountId,
            @RequestBody ReviewRequest request) {
        return AccountView.masked(accounts.review(admin, accountId, request.status(), request.reason()));
    }

    @Operation(summary = "List payouts", description = "Newest first; page and limit are clamped (limit 1-100, "
            + "default 20). Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @GetMapping(LEGACY + "/payouts")
    public PayoutListView<BigDecimal> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return PayoutViews.LEGACY.list(payouts.list(status, storeId, page, limit));
    }

    @Operation(summary = "List payouts (v1 money)", description = "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @GetMapping(V1 + "/payouts")
    public PayoutListView<MoneyResponse> listV1(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return PayoutViews.V1.list(payouts.list(status, storeId, page, limit));
    }

    @Operation(summary = "Create a payout for a store", description = "Locks the store's ready lines into a PENDING "
            + "payout; with paid, records the transfer at once. Errors: 403 FORBIDDEN, 404 STORE_NOT_FOUND, "
            + "409 NO_PAYOUT_ACCOUNT, 409 PAYOUT_ACCOUNT_UNVERIFIED, 409 PAYOUT_IN_PROGRESS, 409 NOTHING_TO_PAY, "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(LEGACY + "/payouts")
    @ResponseStatus(HttpStatus.CREATED)
    public PayoutView<BigDecimal> create(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody CreatePayoutRequest request) {
        return PayoutViews.LEGACY.payout(payouts.create(admin, request.storeId(), paid(request.paid())), false);
    }

    @Operation(summary = "Create a payout (v1 money)", description = "Errors: 403 FORBIDDEN, 404 STORE_NOT_FOUND, "
            + "409 PAYOUT_IN_PROGRESS, 409 NOTHING_TO_PAY, 422 VALIDATION_ERROR.")
    @PostMapping(V1 + "/payouts")
    @ResponseStatus(HttpStatus.CREATED)
    public PayoutView<MoneyResponse> createV1(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody CreatePayoutRequest request) {
        return PayoutViews.V1.payout(payouts.create(admin, request.storeId(), paid(request.paid())), false);
    }

    @Operation(summary = "Create payouts for every due store", description = "Only on the scheduled payout day "
            + "(Asia/Phnom_Penh); other days list the due stores as skipped. dryRun writes nothing. "
            + "Errors: 403 FORBIDDEN.")
    @PostMapping(LEGACY + "/payouts/run-due")
    public RunDueView<BigDecimal> runDue(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody(required = false) RunDueRequest request) {
        return PayoutViews.LEGACY.runDue(payouts.runDue(admin, dryRun(request)));
    }

    @Operation(summary = "Create payouts for every due store (v1 money)", description = "Errors: 403 FORBIDDEN.")
    @PostMapping(V1 + "/payouts/run-due")
    public RunDueView<MoneyResponse> runDueV1(
            @Parameter(hidden = true) CurrentUser admin, @RequestBody(required = false) RunDueRequest request) {
        return PayoutViews.V1.runDue(payouts.runDue(admin, dryRun(request)));
    }

    @Operation(summary = "Record the transfer for a payout", description = "proofUrl is an image or PDF data URL "
            + "(5 MB) on input; it is stored and only its URL returned. Errors: 403 FORBIDDEN, 404 PAYOUT_NOT_FOUND, "
            + "409 PAYOUT_NOT_PENDING, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping(LEGACY + "/payouts/{payoutId}/paid")
    public PayoutView<BigDecimal> markPaid(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID payoutId, @RequestBody PaidRequest request) {
        return PayoutViews.LEGACY.payout(payouts.markPaid(admin, payoutId, request.toInput()), false);
    }

    @Operation(summary = "Record the transfer (v1 money)", description = "Errors: 403 FORBIDDEN, 404 PAYOUT_NOT_FOUND, "
            + "409 PAYOUT_NOT_PENDING, 422 VALIDATION_ERROR.")
    @PostMapping(V1 + "/payouts/{payoutId}/paid")
    public PayoutView<MoneyResponse> markPaidV1(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID payoutId, @RequestBody PaidRequest request) {
        return PayoutViews.V1.payout(payouts.markPaid(admin, payoutId, request.toInput()), false);
    }

    @Operation(summary = "Cancel a pending payout", description = "Releases its lines (BR-25). reason is 3-500 "
            + "characters. Errors: 403 FORBIDDEN, 404 PAYOUT_NOT_FOUND, 409 PAYOUT_NOT_PENDING, 422 VALIDATION_ERROR.")
    @PostMapping(LEGACY + "/payouts/{payoutId}/cancel")
    public PayoutView<BigDecimal> cancel(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID payoutId, @RequestBody CancelRequest request) {
        return PayoutViews.LEGACY.payout(payouts.cancel(admin, payoutId, request.reason()), false);
    }

    @Operation(summary = "Cancel a pending payout (v1 money)", description = "Errors: 403 FORBIDDEN, "
            + "404 PAYOUT_NOT_FOUND, 409 PAYOUT_NOT_PENDING, 422 VALIDATION_ERROR.")
    @PostMapping(V1 + "/payouts/{payoutId}/cancel")
    public PayoutView<MoneyResponse> cancelV1(
            @Parameter(hidden = true) CurrentUser admin, @PathVariable UUID payoutId, @RequestBody CancelRequest request) {
        return PayoutViews.V1.payout(payouts.cancel(admin, payoutId, request.reason()), false);
    }

    private static PaidInput paid(PaidRequest request) {
        return request == null ? null : request.toInput();
    }

    private static boolean dryRun(RunDueRequest request) {
        return request != null && Boolean.TRUE.equals(request.dryRun());
    }
}
