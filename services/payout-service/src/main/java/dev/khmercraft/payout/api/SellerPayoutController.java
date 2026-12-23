package dev.khmercraft.payout.api;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.payout.api.PayoutRequests.AccountRequest;
import dev.khmercraft.payout.api.PayoutViews.AccountView;
import dev.khmercraft.payout.api.PayoutViews.FinanceView;
import dev.khmercraft.payout.api.PayoutViews.PayoutView;
import dev.khmercraft.payout.api.PayoutViews.SettingsView;
import dev.khmercraft.payout.api.PayoutViews.SummaryView;
import dev.khmercraft.payout.service.AccountService;
import dev.khmercraft.payout.service.PayoutService;
import dev.khmercraft.payout.service.SettingsService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Payout settings, the seller's own payouts screen, and payout receipts (§20.12). */
@Tag(name = "Payouts")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerPayoutController {

    private final SettingsService settings;
    private final PayoutService payouts;
    private final AccountService accounts;

    public SellerPayoutController(SettingsService settings, PayoutService payouts, AccountService accounts) {
        this.settings = settings;
        this.payouts = payouts;
        this.accounts = accounts;
    }

    @Operation(summary = "Platform payout settings", description = "Any signed-in user. nextPayoutDate is computed in "
            + "Asia/Phnom_Penh (BR-27).")
    @GetMapping("/api/payouts/settings")
    public SettingsView<BigDecimal> settings(@Parameter(hidden = true) CurrentUser caller) {
        return PayoutViews.LEGACY.settings(settings.view());
    }

    @Operation(summary = "Platform payout settings (v1 money)")
    @GetMapping("/api/v1/payouts/settings")
    public SettingsView<MoneyResponse> settingsV1(@Parameter(hidden = true) CurrentUser caller) {
        return PayoutViews.V1.settings(settings.view());
    }

    @Operation(summary = "The caller's store payouts summary", description = "Owner only: balances derived from the "
            + "ledger, unpaid lines, the full payout account and the last 50 payouts. Errors: 404 STORE_NOT_FOUND "
            + "(missing or another seller's store), 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping("/api/payouts/my-stores/{storeId}")
    public SummaryView<BigDecimal> summary(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return PayoutViews.LEGACY.summary(payouts.summary(caller, storeId));
    }

    @Operation(summary = "The caller's store payouts summary (v1 money)", description = "Errors: 404 STORE_NOT_FOUND.")
    @GetMapping("/api/v1/payouts/my-stores/{storeId}")
    public SummaryView<MoneyResponse> summaryV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return PayoutViews.V1.summary(payouts.summary(caller, storeId));
    }

    @Operation(summary = "The caller's store finance totals (§20.7)", description = "Owner only: available, onHold, "
            + "grossSales, commission, and nextPayoutDate derived from the payout ledger. Errors: 404 STORE_NOT_FOUND "
            + "(missing or another seller's store), 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping("/api/sellers/my-stores/{storeId}/finance")
    public FinanceView<BigDecimal> finance(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return PayoutViews.LEGACY.finance(payouts.summary(caller, storeId));
    }

    @Operation(summary = "The caller's store finance totals (v1 money)", description = "Errors: 404 STORE_NOT_FOUND.")
    @GetMapping("/api/v1/sellers/my-stores/{storeId}/finance")
    public FinanceView<MoneyResponse> financeV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return PayoutViews.V1.finance(payouts.summary(caller, storeId));
    }

    @Operation(summary = "Save the store's payout account", description = "Owner only. Any save resets the account to "
            + "PENDING_VERIFICATION. khqrImage is a PNG, JPG or WebP data URL (5 MB) on input; the response is masked "
            + "and carries no image. Errors: 404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PutMapping({"/api/payouts/my-stores/{storeId}/account", "/api/v1/payouts/my-stores/{storeId}/account"})
    public AccountView saveAccount(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID storeId,
            @RequestBody AccountRequest request) {
        return AccountView.masked(accounts.save(caller, storeId, request.toInput()));
    }

    @Operation(summary = "One payout with its lines and receipt", description = "The store owner or an admin. "
            + "Errors: 404 PAYOUT_NOT_FOUND (missing or someone else's payout).")
    @GetMapping("/api/payouts/{payoutId}")
    public PayoutView<BigDecimal> detail(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID payoutId) {
        return PayoutViews.LEGACY.payout(payouts.detail(caller, payoutId), true);
    }

    @Operation(summary = "One payout (v1 money)", description = "Errors: 404 PAYOUT_NOT_FOUND.")
    @GetMapping("/api/v1/payouts/{payoutId}")
    public PayoutView<MoneyResponse> detailV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID payoutId) {
        return PayoutViews.V1.payout(payouts.detail(caller, payoutId), true);
    }
}
