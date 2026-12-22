package dev.khmercraft.payout.api;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payout.api.PayoutViews.SettingsView;
import dev.khmercraft.payout.service.SettingsService;
import dev.khmercraft.payout.service.SettingsService.SettingsUpdate;
import io.swagger.v3.oas.annotations.Hidden;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payout settings for admin-service's {@code /api/admin/settings} (P12-T12, Q-125): the same read and audited update
 * as {@code /api/payouts/admin/settings}, for the admin named in the body. The admin's IP and user agent arrive as
 * {@code X-Forwarded-For} and {@code User-Agent} for the audit row (Q-124). Service token only (ADR-0025); not in the
 * exported OpenAPI document.
 */
@Hidden
@RestController
public class InternalAdminPayoutController {

    private final SettingsService settings;

    public InternalAdminPayoutController(SettingsService settings) {
        this.settings = settings;
    }

    /** The body of {@code PUT /api/payouts/admin/settings} plus the acting admin. */
    public record SettingsChange(
            UUID actorUserId,
            BigDecimal commissionRate,
            String payoutSchedule,
            Integer payoutWeekday,
            Integer holdDays,
            BigDecimal minimumPayout) {
    }

    @GetMapping("/internal/admin/payout-settings")
    public SettingsView<BigDecimal> settings() {
        return PayoutViews.LEGACY.settings(settings.view());
    }

    @PutMapping("/internal/admin/payout-settings")
    public SettingsView<BigDecimal> update(@RequestBody SettingsChange change) {
        if (change.actorUserId() == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Validation failed",
                    Map.of("actorUserId", "is required"));
        }
        return PayoutViews.LEGACY.settings(settings.update(change.actorUserId(), new SettingsUpdate(
                change.commissionRate(), change.payoutSchedule(), change.payoutWeekday(), change.holdDays(),
                change.minimumPayout())));
    }
}
