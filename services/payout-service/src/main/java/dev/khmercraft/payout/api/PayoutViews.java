package dev.khmercraft.payout.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.payout.domain.AccountMask;
import dev.khmercraft.payout.domain.AccountSnapshot;
import dev.khmercraft.payout.domain.CollectedBy;
import dev.khmercraft.payout.domain.LedgerEntry;
import dev.khmercraft.payout.domain.PayoutAccount;
import dev.khmercraft.payout.domain.PayoutAccountStatus;
import dev.khmercraft.payout.domain.PayoutLine;
import dev.khmercraft.payout.domain.PayoutMethod;
import dev.khmercraft.payout.domain.PayoutStatus;
import dev.khmercraft.payout.domain.ScheduleType;
import dev.khmercraft.payout.domain.SellerPayout;
import dev.khmercraft.payout.domain.StoreBalance;
import dev.khmercraft.payout.service.AccountService.AccountListing;
import dev.khmercraft.payout.service.PayoutService.AdminBalances;
import dev.khmercraft.payout.service.PayoutService.BalanceRow;
import dev.khmercraft.payout.service.PayoutService.PayoutPage;
import dev.khmercraft.payout.service.PayoutService.PayoutRecord;
import dev.khmercraft.payout.service.PayoutService.RunDueResult;
import dev.khmercraft.payout.service.PayoutService.SellerSummary;
import dev.khmercraft.payout.service.PayoutService.Skipped;
import dev.khmercraft.payout.service.SettingsService.SettingsState;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Response shapes of §20.12, kept field for field with the legacy API (A-3). Each money-bearing
 * view is generic in its money type: legacy paths use plain numbers, {@code /api/v1} uses
 * {@code {"amount":"12.50","currency":"USD"}} (C-9). Account numbers are masked everywhere except
 * the owner's own summary (A-16, PAYOUT-11), and no view ever carries base64 (A-15).
 */
public final class PayoutViews {

    /** Plain numbers for the legacy paths. */
    public static final Mapper<BigDecimal> LEGACY = new Mapper<>(Function.identity());
    /** {@code MoneyResponse} for {@code /api/v1}. */
    public static final Mapper<MoneyResponse> V1 = new Mapper<>(MoneyResponse::usd);

    private PayoutViews() {
    }

    public record SettingsView<M>(
            BigDecimal commissionRate,
            ScheduleType payoutSchedule,
            int payoutWeekday,
            int holdDays,
            M minimumPayout,
            @LegacyTimestamp Instant nextPayoutDate,
            @LegacyTimestamp Instant updatedAt) {
    }

    public record AccountView(
            UUID id,
            UUID storeId,
            PayoutMethod method,
            String bankName,
            String accountName,
            String accountNumber,
            String phone,
            String khqrImage,
            boolean hasKhqr,
            PayoutAccountStatus status,
            @LegacyTimestamp Instant verifiedAt,
            String rejectionReason,
            @LegacyTimestamp Instant updatedAt) {

        /** The owner's own full view: the whole account number and the KHQR image URL. */
        public static AccountView full(PayoutAccount account) {
            return account == null ? null : of(account, true);
        }

        /** Every other view: the last four digits only, and no KHQR image. */
        public static AccountView masked(PayoutAccount account) {
            return account == null ? null : of(account, false);
        }

        private static AccountView of(PayoutAccount account, boolean full) {
            return new AccountView(
                    account.getId(),
                    account.getStoreId(),
                    account.getMethod(),
                    account.getBankName(),
                    account.getAccountName(),
                    full ? account.getAccountNumber() : AccountMask.mask(account.getAccountNumber()),
                    account.getPhone(),
                    full ? account.getKhqrImageUrl() : null,
                    account.getKhqrImageUrl() != null,
                    account.getStatus(),
                    account.getVerifiedAt(),
                    account.getRejectionReason(),
                    account.getUpdatedAt());
        }
    }

    /** An account in the admin queue: the account fields plus the store it pays. */
    public record AccountListItem(@JsonUnwrapped AccountView account, String storeName, String storeSlug) {

        public static AccountListItem from(AccountListing listing) {
            return new AccountListItem(AccountView.masked(listing.account()), listing.storeName(), listing.storeSlug());
        }
    }

    public record LineView<M>(
            UUID orderId,
            String orderNumber,
            String paymentMethod,
            CollectedBy collectedBy,
            @LegacyTimestamp Instant deliveredAt,
            @LegacyTimestamp Instant releasesAt,
            M gross,
            M refunded,
            M commission,
            M net,
            @JsonInclude(JsonInclude.Include.NON_NULL) String status) {
    }

    /** BR-28: the account the payout was sent to, as it was then, masked. */
    public record SnapshotView(String method, String bankName, String accountName, String accountNumber) {

        static SnapshotView of(AccountSnapshot snapshot) {
            return snapshot == null ? null : new SnapshotView(
                    snapshot.method(), snapshot.bankName(), snapshot.accountName(), AccountMask.mask(snapshot.accountNumber()));
        }
    }

    public record PayoutView<M>(
            UUID id,
            String payoutNumber,
            UUID storeId,
            String storeName,
            M amount,
            String currency,
            BigDecimal commissionRate,
            M grossSales,
            M commissionTotal,
            long orderCount,
            SnapshotView account,
            PayoutStatus status,
            String reference,
            boolean hasProof,
            @JsonInclude(JsonInclude.Include.NON_NULL) Optional<String> proofUrl,
            String note,
            @LegacyTimestamp Instant paidAt,
            @LegacyTimestamp Instant cancelledAt,
            String cancelReason,
            @LegacyTimestamp Instant createdAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<LineView<M>> lines) {
    }

    public record BalanceView<M>(M available, M onHold, M pendingDelivery, M paidOut, M inProcessing) {
    }

    /**
     * Compact §20.7 seller finance view ({@code GET /api/sellers/my-stores/{storeId}/finance}).
     */
    public record FinanceView<M>(
            M available,
            M onHold,
            M grossSales,
            M commission,
            @LegacyTimestamp Instant nextPayoutDate) {
    }

    /**
     * The seller summary: the §20.12 top-level figures plus the legacy screen's blocks.
     * {@code balance.pendingDelivery} is {@code null}: payout-service does not see undelivered
     * orders (Q-82).
     */
    public record SummaryView<M>(
            M available,
            M onHold,
            M grossSales,
            M commission,
            List<LineView<M>> lines,
            SettingsView<M> settings,
            AccountView account,
            BalanceView<M> balance,
            List<PayoutView<M>> payouts) {
    }

    public record PendingPayoutView<M>(UUID id, String payoutNumber, M amount) {
    }

    public record StoreRowView<M>(
            UUID storeId,
            String storeName,
            String slug,
            M available,
            M onHold,
            int readyOrders,
            M grossSales,
            M commission,
            AccountView account,
            PendingPayoutView<M> pendingPayout,
            @LegacyTimestamp Instant lastPaidAt,
            M totalPaid,
            boolean due,
            boolean canPay,
            String blockedReason) {
    }

    public record TotalsView<M>(
            M dueNow, int dueStores, M onHold, M owedBySellers, M commissionEarned, long accountsToVerify, int pendingPayouts) {
    }

    public record PaginationView(int page, int limit, long total, int totalPages) {
    }

    public record BalancesView<M>(
            SettingsView<M> settings, TotalsView<M> totals, List<StoreRowView<M>> stores, PaginationView pagination) {
    }

    public record PayoutListView<M>(List<PayoutView<M>> payouts, M paidAllTime, PaginationView pagination) {
    }

    public record SkippedView(UUID storeId, String storeName, String reason) {

        static SkippedView of(Skipped skipped) {
            return new SkippedView(skipped.storeId(), skipped.storeName(), skipped.reason());
        }
    }

    public record RunDueView<M>(List<PayoutView<M>> created, List<SkippedView> skipped) {
    }

    /** Builds the views with one money representation. */
    public static final class Mapper<M> {

        private final Function<BigDecimal, M> money;

        Mapper(Function<BigDecimal, M> money) {
            this.money = money;
        }

        private M money(BigDecimal amount) {
            return amount == null ? null : money.apply(amount);
        }

        public SettingsView<M> settings(SettingsState state) {
            return new SettingsView<>(
                    state.commissionRate(),
                    state.payoutSchedule(),
                    state.payoutWeekday(),
                    state.holdDays(),
                    money(state.minimumPayout()),
                    state.nextPayoutDate().atStartOfDay(ZoneOffset.UTC).toInstant(),
                    state.updatedAt());
        }

        LineView<M> openLine(LedgerEntry line, Instant now) {
            return new LineView<>(
                    line.getOrderId(), line.getOrderNumber(), line.getPaymentMethod(), line.getCollectedBy(),
                    line.getDeliveredAt(), line.getAvailableAt(), money(line.getGross()), money(line.getRefunded()),
                    money(line.getCommission()), money(line.getNet()), line.isAvailableAt(now) ? "AVAILABLE" : "ON_HOLD");
        }

        LineView<M> payoutLine(PayoutLine line) {
            return new LineView<>(
                    line.getOrderId(), line.getOrderNumber(), line.getPaymentMethod(), line.getCollectedBy(),
                    line.getDeliveredAt(), null, money(line.getGross()), money(line.getRefunded()),
                    money(line.getCommission()), money(line.getNet()), null);
        }

        /** {@code detail}: the receipt URL is included (possibly {@code null}); lists omit the key. */
        public PayoutView<M> payout(PayoutRecord record, boolean detail) {
            SellerPayout payout = record.payout();
            return new PayoutView<>(
                    payout.getId(),
                    payout.getPayoutNumber(),
                    payout.getStoreId(),
                    payout.getStoreName(),
                    money(payout.getAmount()),
                    payout.getCurrency(),
                    payout.getCommissionRate(),
                    money(payout.getGrossSales()),
                    money(payout.getCommissionTotal()),
                    record.orderCount(),
                    SnapshotView.of(payout.getAccountSnapshot()),
                    payout.getStatus(),
                    payout.getReference(),
                    payout.getProofUrl() != null,
                    detail ? Optional.ofNullable(payout.getProofUrl()) : null,
                    payout.getNote(),
                    payout.getPaidAt(),
                    payout.getCancelledAt(),
                    payout.getCancelReason(),
                    payout.getCreatedAt(),
                    record.lines() == null ? null : record.lines().stream().map(this::payoutLine).toList());
        }

        public FinanceView<M> finance(SellerSummary summary) {
            StoreBalance balance = summary.balance();
            return new FinanceView<>(
                    money(balance.available()),
                    money(balance.onHold()),
                    money(balance.grossSales()),
                    money(balance.commission()),
                    summary.settings().nextPayoutDate().atStartOfDay(ZoneOffset.UTC).toInstant());
        }

        public SummaryView<M> summary(SellerSummary summary) {
            StoreBalance balance = summary.balance();
            List<LineView<M>> lines = Stream.concat(balance.availableLines().stream(), balance.onHoldLines().stream())
                    .sorted((left, right) -> right.getDeliveredAt().compareTo(left.getDeliveredAt()))
                    .map(line -> openLine(line, summary.now()))
                    .toList();
            return new SummaryView<>(
                    money(balance.available()),
                    money(balance.onHold()),
                    money(balance.grossSales()),
                    money(balance.commission()),
                    lines,
                    settings(summary.settings()),
                    AccountView.full(summary.account()),
                    new BalanceView<>(money(balance.available()), money(balance.onHold()), null,
                            money(summary.paidOut()), money(summary.inProcessing())),
                    summary.payouts().stream().map(record -> payout(record, false)).toList());
        }

        public BalancesView<M> balances(AdminBalances balances) {
            return new BalancesView<>(
                    settings(balances.settings()),
                    new TotalsView<>(
                            money(balances.totals().dueNow()),
                            balances.totals().dueStores(),
                            money(balances.totals().onHold()),
                            money(balances.totals().owedBySellers()),
                            money(balances.totals().commissionEarned()),
                            balances.totals().accountsToVerify(),
                            balances.totals().pendingPayouts()),
                    balances.stores().stream().map(this::storeRow).toList(),
                    new PaginationView(balances.page(), balances.limit(), balances.total(), balances.totalPages()));
        }

        private StoreRowView<M> storeRow(BalanceRow row) {
            StoreBalance balance = row.balance();
            SellerPayout pending = row.pendingPayout();
            return new StoreRowView<>(
                    row.storeId(),
                    row.storeName(),
                    row.slug(),
                    money(balance.available()),
                    money(balance.onHold()),
                    balance.readyOrders(),
                    money(balance.grossSales()),
                    money(balance.commission()),
                    AccountView.masked(row.account()),
                    pending == null ? null
                            : new PendingPayoutView<>(pending.getId(), pending.getPayoutNumber(), money(pending.getAmount())),
                    row.lastPaidAt(),
                    money(row.totalPaid()),
                    row.due(),
                    row.canPay(),
                    row.blockedReason());
        }

        public PayoutListView<M> list(PayoutPage page) {
            return new PayoutListView<>(
                    page.payouts().stream().map(record -> payout(record, false)).toList(),
                    money(page.paidAllTime()),
                    new PaginationView(page.page(), page.limit(), page.total(), page.totalPages()));
        }

        public RunDueView<M> runDue(RunDueResult result) {
            return new RunDueView<>(
                    result.created().stream().map(record -> payout(record, false)).toList(),
                    result.skipped().stream().map(SkippedView::of).toList());
        }
    }
}
