package dev.khmercraft.admin.api;

import dev.khmercraft.admin.domain.AdminViews.Settings;
import dev.khmercraft.common.api.LegacyTimestamp;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * The settings answer (Q-125): payout's settings view, with its timestamps written as payout writes them, plus
 * {@code planPrices}. {@code commissionRate} is a percentage, not money.
 */
public record SettingsView<M>(BigDecimal commissionRate, String payoutSchedule, int payoutWeekday, int holdDays,
        M minimumPayout, @LegacyTimestamp Instant nextPayoutDate, @LegacyTimestamp Instant updatedAt,
        Map<String, M> planPrices) {

    static <M> SettingsView<M> of(Settings<M> settings) {
        return new SettingsView<>(settings.commissionRate(), settings.payoutSchedule(), settings.payoutWeekday(),
                settings.holdDays(), settings.minimumPayout(), settings.nextPayoutDate(), settings.updatedAt(),
                settings.planPrices());
    }
}
