package dev.khmercraft.payout.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The single platform settings row (BR-26); {@code key = 'platform'}. */
@Entity
@Table(name = "platform_settings")
public class PlatformSettings {

    public static final String PLATFORM_KEY = "platform";

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 40)
    private String key;

    @Column(name = "commission_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal commissionRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "payout_schedule", nullable = false, length = 20)
    private ScheduleType payoutSchedule;

    @Column(name = "payout_weekday", nullable = false)
    private int payoutWeekday;

    @Column(name = "hold_days", nullable = false)
    private int holdDays;

    @Column(name = "minimum_payout", nullable = false, precision = 14, scale = 2)
    private BigDecimal minimumPayout;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UUID getId() {
        return id;
    }

    public BigDecimal getCommissionRate() {
        return commissionRate;
    }

    public void setCommissionRate(BigDecimal commissionRate) {
        this.commissionRate = commissionRate;
    }

    public ScheduleType getPayoutSchedule() {
        return payoutSchedule;
    }

    public void setPayoutSchedule(ScheduleType payoutSchedule) {
        this.payoutSchedule = payoutSchedule;
    }

    public int getPayoutWeekday() {
        return payoutWeekday;
    }

    public void setPayoutWeekday(int payoutWeekday) {
        this.payoutWeekday = payoutWeekday;
    }

    public int getHoldDays() {
        return holdDays;
    }

    public void setHoldDays(int holdDays) {
        this.holdDays = holdDays;
    }

    public BigDecimal getMinimumPayout() {
        return minimumPayout;
    }

    public void setMinimumPayout(BigDecimal minimumPayout) {
        this.minimumPayout = minimumPayout;
    }

    public void setUpdatedBy(UUID updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
