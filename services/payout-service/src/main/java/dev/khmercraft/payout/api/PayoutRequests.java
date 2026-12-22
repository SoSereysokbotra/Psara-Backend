package dev.khmercraft.payout.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.payout.service.AccountService.AccountInput;
import dev.khmercraft.payout.service.PayoutService.PaidInput;
import dev.khmercraft.payout.service.SettingsService.SettingsUpdate;
import java.math.BigDecimal;
import java.util.UUID;

/** Request bodies of §20.12; validation lives in the services so both paths share it. */
public final class PayoutRequests {

    private PayoutRequests() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AccountRequest(
            String method, String bankName, String accountName, String accountNumber, String phone, String khqrImage) {

        AccountInput toInput() {
            return new AccountInput(method, bankName, accountName, accountNumber, phone, khqrImage);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SettingsRequest(
            BigDecimal commissionRate, String payoutSchedule, Integer payoutWeekday, Integer holdDays, BigDecimal minimumPayout) {

        SettingsUpdate toUpdate() {
            return new SettingsUpdate(commissionRate, payoutSchedule, payoutWeekday, holdDays, minimumPayout);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReviewRequest(String status, String reason) {
    }

    /** {@code proofUrl} is an image or PDF data URL on input only; responses carry the stored URL. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaidRequest(String reference, String proofUrl, String note) {

        PaidInput toInput() {
            return new PaidInput(reference, proofUrl, note);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreatePayoutRequest(UUID storeId, PaidRequest paid) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RunDueRequest(Boolean dryRun) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CancelRequest(String reason) {
    }
}
