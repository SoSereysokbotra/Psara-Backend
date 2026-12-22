package dev.khmercraft.pos.domain;

import dev.khmercraft.pos.domain.ShiftReconciliation.Drawer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A cashier's shift on a register (§6.2 {@code pos_shifts}). The money columns change only through
 * {@link ShiftReconciliation}; {@code @Version} stops a second close (P11-T11).
 */
@Entity
@Table(name = "pos_shifts")
public class PosShift {

    private static final int NOTES_MAX = 500;

    @Id
    private UUID id;

    @Column(name = "legacy_id", length = 24)
    private String legacyId;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "seller_user_id", nullable = false)
    private UUID sellerUserId;

    @Column(name = "register_id")
    private UUID registerId;

    @Column(name = "register_name", length = 80)
    private String registerName;

    @Column(name = "cashier_id", nullable = false)
    private UUID cashierId;

    @Column(name = "cashier_name", nullable = false, length = 160)
    private String cashierName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PosShiftStatus status;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "starting_cash", nullable = false, precision = 14, scale = 2)
    private BigDecimal startingCash;

    @Column(name = "cash_sales", nullable = false, precision = 14, scale = 2)
    private BigDecimal cashSales;

    @Column(name = "khqr_sales", nullable = false, precision = 14, scale = 2)
    private BigDecimal khqrSales;

    @Column(name = "total_sales", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalSales;

    @Column(name = "cash_in", nullable = false, precision = 14, scale = 2)
    private BigDecimal cashIn;

    @Column(name = "cash_out", nullable = false, precision = 14, scale = 2)
    private BigDecimal cashOut;

    @Column(name = "refunds_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal refundsTotal;

    @Column(name = "returns_count", nullable = false)
    private int returnsCount;

    @Column(name = "voids_count", nullable = false)
    private int voidsCount;

    @Column(name = "expected_cash", nullable = false, precision = 14, scale = 2)
    private BigDecimal expectedCash;

    @Column(name = "actual_cash", precision = 14, scale = 2)
    private BigDecimal actualCash;

    @Column(precision = 14, scale = 2)
    private BigDecimal variance;

    @Column(length = NOTES_MAX)
    private String notes;

    /** A wrapper, so Spring Data sees a new shift as new and persists it without a lookup. */
    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PosShift() {
    }

    public PosShift(UUID id, UUID storeId, UUID sellerUserId, PosRegister register, UUID cashierId, String cashierName,
            BigDecimal startingCash, String notes, Instant now) {
        this.id = id;
        this.storeId = storeId;
        this.sellerUserId = sellerUserId;
        this.registerId = register.getId();
        this.registerName = register.getName();
        this.cashierId = cashierId;
        this.cashierName = cashierName;
        this.status = PosShiftStatus.OPEN;
        this.openedAt = now;
        this.notes = notes;
        this.createdAt = now;
        apply(ShiftReconciliation.open(startingCash), now);
    }

    public boolean isOpen() {
        return status == PosShiftStatus.OPEN;
    }

    public Drawer drawer() {
        return new Drawer(startingCash, cashSales, khqrSales, totalSales, cashIn, cashOut, refundsTotal, expectedCash);
    }

    public void apply(Drawer drawer, Instant now) {
        this.startingCash = drawer.startingCash();
        this.cashSales = drawer.cashSales();
        this.khqrSales = drawer.khqrSales();
        this.totalSales = drawer.totalSales();
        this.cashIn = drawer.cashIn();
        this.cashOut = drawer.cashOut();
        this.refundsTotal = drawer.refundsTotal();
        this.expectedCash = drawer.expectedCash();
        this.updatedAt = now;
    }

    public void countReturn() {
        this.returnsCount++;
    }

    public void countVoid() {
        this.voidsCount++;
    }

    /** Legacy appends closing notes to the opening ones with {@code " | "}. */
    public void close(BigDecimal counted, String closingNotes, Instant now) {
        this.status = PosShiftStatus.CLOSED;
        this.closedAt = now;
        this.actualCash = counted;
        this.variance = ShiftReconciliation.variance(counted, expectedCash);
        if (closingNotes != null) {
            String joined = notes == null ? closingNotes : notes + " | " + closingNotes;
            this.notes = joined.length() > NOTES_MAX ? joined.substring(0, NOTES_MAX) : joined;
        }
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getLegacyId() {
        return legacyId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getSellerUserId() {
        return sellerUserId;
    }

    public UUID getRegisterId() {
        return registerId;
    }

    public String getRegisterName() {
        return registerName;
    }

    public UUID getCashierId() {
        return cashierId;
    }

    public String getCashierName() {
        return cashierName;
    }

    public PosShiftStatus getStatus() {
        return status;
    }

    public Instant getOpenedAt() {
        return openedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public BigDecimal getStartingCash() {
        return startingCash;
    }

    public BigDecimal getCashSales() {
        return cashSales;
    }

    public BigDecimal getKhqrSales() {
        return khqrSales;
    }

    public BigDecimal getTotalSales() {
        return totalSales;
    }

    public BigDecimal getCashIn() {
        return cashIn;
    }

    public BigDecimal getCashOut() {
        return cashOut;
    }

    public BigDecimal getRefundsTotal() {
        return refundsTotal;
    }

    public int getReturnsCount() {
        return returnsCount;
    }

    public int getVoidsCount() {
        return voidsCount;
    }

    public BigDecimal getExpectedCash() {
        return expectedCash;
    }

    public BigDecimal getActualCash() {
        return actualCash;
    }

    public BigDecimal getVariance() {
        return variance;
    }

    public String getNotes() {
        return notes;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
