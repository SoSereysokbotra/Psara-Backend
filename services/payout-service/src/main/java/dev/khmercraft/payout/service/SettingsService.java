package dev.khmercraft.payout.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payout.domain.LedgerEntry;
import dev.khmercraft.payout.domain.LedgerStatus;
import dev.khmercraft.payout.domain.PayoutSchedule;
import dev.khmercraft.payout.domain.PlatformSettings;
import dev.khmercraft.payout.domain.ScheduleType;
import dev.khmercraft.payout.repo.LedgerRepository;
import dev.khmercraft.payout.repo.PlatformSettingsRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Platform payout settings (BR-26, BR-27) and their admin update (P9-T11). */
@Service
public class SettingsService {

    private static final BigDecimal MAX_RATE = BigDecimal.valueOf(50);
    private static final BigDecimal MAX_MINIMUM = BigDecimal.valueOf(10_000);

    private final PlatformSettingsRepository settings;
    private final LedgerRepository ledger;
    private final PayoutAuditor audit;
    private final Clock clock;

    public SettingsService(
            PlatformSettingsRepository settings, LedgerRepository ledger, PayoutAuditor audit, Clock clock) {
        this.settings = settings;
        this.ledger = ledger;
        this.audit = audit;
        this.clock = clock;
    }

    /** The settings as shown to callers, with the next payout day computed in Phnom Penh. */
    public record SettingsState(
            BigDecimal commissionRate,
            ScheduleType payoutSchedule,
            int payoutWeekday,
            int holdDays,
            BigDecimal minimumPayout,
            LocalDate nextPayoutDate,
            Instant updatedAt) {
    }

    /** A partial update; {@code null} keeps the current value. */
    public record SettingsUpdate(
            BigDecimal commissionRate,
            String payoutSchedule,
            Integer payoutWeekday,
            Integer holdDays,
            BigDecimal minimumPayout) {
    }

    @Transactional(readOnly = true)
    public SettingsState view() {
        return state(current());
    }

    PlatformSettings current() {
        return settings.findByKey(PlatformSettings.PLATFORM_KEY)
                .orElseThrow(() -> new IllegalStateException("platform_settings seed row is missing (V2 migration)"));
    }

    SettingsState state(PlatformSettings current) {
        return new SettingsState(
                current.getCommissionRate(),
                current.getPayoutSchedule(),
                current.getPayoutWeekday(),
                current.getHoldDays(),
                current.getMinimumPayout(),
                PayoutSchedule.nextPayoutDate(current.getPayoutSchedule(), current.getPayoutWeekday(), PayoutTime.today(clock)),
                current.getUpdatedAt());
    }

    /**
     * Applies the update, audits it, and re-settles every unpaid ledger line at the new rate and hold
     * window, as the legacy API computes unpaid balances at the current settings. Lines already in
     * a payout keep their frozen figures (BR-28).
     */
    @Transactional
    public SettingsState update(CurrentUser admin, SettingsUpdate input) {
        return update(admin.id(), input);
    }

    /** The same update for an admin acting through admin-service's settings route (Q-125). */
    @Transactional
    public SettingsState update(UUID actorId, SettingsUpdate input) {
        ScheduleType schedule = validate(input);
        PlatformSettings current = settings.findByKeyForUpdate(PlatformSettings.PLATFORM_KEY)
                .orElseThrow(() -> new IllegalStateException("platform_settings seed row is missing (V2 migration)"));
        Map<String, Object> before = snapshot(current);
        if (input.commissionRate() != null) {
            current.setCommissionRate(input.commissionRate().setScale(2, RoundingMode.HALF_UP));
        }
        if (schedule != null) {
            current.setPayoutSchedule(schedule);
        }
        if (input.payoutWeekday() != null) {
            current.setPayoutWeekday(input.payoutWeekday());
        }
        if (input.holdDays() != null) {
            current.setHoldDays(input.holdDays());
        }
        if (input.minimumPayout() != null) {
            current.setMinimumPayout(input.minimumPayout().setScale(2, RoundingMode.HALF_UP));
        }
        Instant now = clock.instant();
        current.setUpdatedBy(actorId);
        current.setUpdatedAt(now);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", before);
        detail.put("after", snapshot(current));
        audit.record(actorId, "SETTINGS_UPDATED", current.getId(), detail);
        List<LedgerEntry> open = ledger.findByStatusIn(List.of(LedgerStatus.PENDING, LedgerStatus.REVERSED));
        for (LedgerEntry line : open) {
            line.resettle(null, current.getCommissionRate(), current.getHoldDays(), now);
        }
        return state(current);
    }

    private static ScheduleType validate(SettingsUpdate input) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (input.commissionRate() != null && outside(input.commissionRate(), MAX_RATE)) {
            errors.put("commissionRate", "must be between 0 and 50");
        }
        ScheduleType schedule = null;
        if (input.payoutSchedule() != null) {
            try {
                schedule = ScheduleType.valueOf(input.payoutSchedule());
            } catch (IllegalArgumentException unknown) {
                errors.put("payoutSchedule", "must be one of WEEKLY, BIWEEKLY, MONTHLY");
            }
        }
        if (input.payoutWeekday() != null && (input.payoutWeekday() < 0 || input.payoutWeekday() > 6)) {
            errors.put("payoutWeekday", "must be between 0 (Sunday) and 6 (Saturday)");
        }
        if (input.holdDays() != null && (input.holdDays() < 0 || input.holdDays() > 60)) {
            errors.put("holdDays", "must be between 0 and 60");
        }
        if (input.minimumPayout() != null && outside(input.minimumPayout(), MAX_MINIMUM)) {
            errors.put("minimumPayout", "must be between 0 and 10000");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid payout settings", errors);
        }
        return schedule;
    }

    private static boolean outside(BigDecimal value, BigDecimal max) {
        return value.signum() < 0 || value.compareTo(max) > 0;
    }

    private static Map<String, Object> snapshot(PlatformSettings current) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("commissionRate", current.getCommissionRate().toPlainString());
        values.put("payoutSchedule", current.getPayoutSchedule().name());
        values.put("payoutWeekday", current.getPayoutWeekday());
        values.put("holdDays", current.getHoldDays());
        values.put("minimumPayout", current.getMinimumPayout().toPlainString());
        return values;
    }
}
