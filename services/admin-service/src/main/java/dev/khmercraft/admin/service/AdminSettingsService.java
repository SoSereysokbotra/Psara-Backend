package dev.khmercraft.admin.service;

import dev.khmercraft.admin.client.UpstreamUnavailableException;
import dev.khmercraft.admin.client.Upstreams;
import dev.khmercraft.admin.client.Upstreams.PayoutSettings;
import dev.khmercraft.admin.client.Upstreams.PayoutSettingsChange;
import dev.khmercraft.admin.domain.AdminViews.Settings;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.RequestOrigin;
import dev.khmercraft.common.domain.ErrorCode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * {@code GET|PUT /api/admin/settings} (§20.13, feature 69): payout-service's settings plus payment-service's plan
 * prices. Each owner validates, applies and audits its own half (Q-124); admin-service writes nothing itself (A-5).
 *
 * <p>TODO(decision): Q-125. The two writes are not atomic. {@code planPrices} is validated here first with payment's
 * own rules, then payout is changed, then payment; if payment then fails the answer is {@code 503} with
 * {@code details.saved = payout}, and repeating the same body is safe.
 */
@Service
public class AdminSettingsService {

    static final BigDecimal MAX_PRICE = BigDecimal.valueOf(10_000);
    private static final Set<String> PRICED_PLANS = Set.of("STANDARD", "PREMIUM");

    private final Upstreams upstreams;

    public AdminSettingsService(Upstreams upstreams) {
        this.upstreams = upstreams;
    }

    /** The body of {@code PUT /api/payouts/admin/settings} plus {@code planPrices} (plan to amount). */
    public record SettingsChange(BigDecimal commissionRate, String payoutSchedule, Integer payoutWeekday,
            Integer holdDays, BigDecimal minimumPayout, Map<String, BigDecimal> planPrices) {

        boolean touchesPayout() {
            return commissionRate != null || payoutSchedule != null || payoutWeekday != null || holdDays != null
                    || minimumPayout != null;
        }

        boolean touchesPrices() {
            return planPrices != null && !planPrices.isEmpty();
        }
    }

    /** Both services must answer, else {@code 503 UPSTREAM_UNAVAILABLE}. */
    public Settings<BigDecimal> view() {
        return settings(upstreams.payoutSettings(), upstreams.planPrices());
    }

    public Settings<BigDecimal> update(UUID adminId, SettingsChange change, RequestOrigin origin) {
        validatePrices(change.planPrices());
        PayoutSettings payout = change.touchesPayout()
                ? upstreams.updatePayoutSettings(new PayoutSettingsChange(adminId, change.commissionRate(),
                        change.payoutSchedule(), change.payoutWeekday(), change.holdDays(), change.minimumPayout()),
                        origin)
                : upstreams.payoutSettings();
        Map<String, BigDecimal> prices;
        try {
            prices = change.touchesPrices()
                    ? upstreams.updatePlanPrices(adminId, change.planPrices(), origin)
                    : upstreams.planPrices();
        } catch (UpstreamUnavailableException failed) {
            if (change.touchesPayout()) {
                throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE,
                        "Payout settings were saved; plan prices were not", Map.of("saved", "payout"));
            }
            throw failed;
        }
        return settings(payout, prices);
    }

    /** payment-service's rules (PlanPriceService), checked before anything is written. */
    static void validatePrices(Map<String, BigDecimal> prices) {
        if (prices == null) {
            return;
        }
        Map<String, String> errors = new LinkedHashMap<>();
        prices.forEach((plan, amount) -> {
            if (!PRICED_PLANS.contains(plan)) {
                errors.put("planPrices." + plan, "must be STANDARD or PREMIUM");
            } else if (amount == null || amount.signum() <= 0 || amount.compareTo(MAX_PRICE) > 0) {
                errors.put("planPrices." + plan, "must be more than 0 and at most 10000");
            }
        });
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid plan prices", errors);
        }
    }

    private static Settings<BigDecimal> settings(PayoutSettings payout, Map<String, BigDecimal> prices) {
        return new Settings<>(payout.commissionRate(), payout.payoutSchedule(), payout.payoutWeekday(),
                payout.holdDays(), payout.minimumPayout(), payout.nextPayoutDate(), payout.updatedAt(), prices);
    }
}
