package dev.khmercraft.payout.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.payout.client.MediaClient;
import dev.khmercraft.payout.domain.LedgerEntry;
import dev.khmercraft.payout.domain.LedgerStatus;
import dev.khmercraft.payout.domain.PayoutAccount;
import dev.khmercraft.payout.domain.PayoutAccountStatus;
import dev.khmercraft.payout.domain.PayoutLine;
import dev.khmercraft.payout.domain.PayoutLineStatus;
import dev.khmercraft.payout.domain.PayoutSchedule;
import dev.khmercraft.payout.domain.PayoutStatus;
import dev.khmercraft.payout.domain.PayoutStore;
import dev.khmercraft.payout.domain.PlatformSettings;
import dev.khmercraft.payout.domain.SellerPayout;
import dev.khmercraft.payout.domain.StoreBalance;
import dev.khmercraft.payout.repo.LedgerRepository;
import dev.khmercraft.payout.repo.PayoutAccountRepository;
import dev.khmercraft.payout.repo.PayoutLineRepository;
import dev.khmercraft.payout.repo.PayoutStoreRepository;
import dev.khmercraft.payout.repo.SellerPayoutRepository;
import dev.khmercraft.payout.repo.SellerPayoutRepository.PaidTotal;
import dev.khmercraft.payout.service.SettingsService.SettingsState;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seller summaries, admin balances and the payout lifecycle (P9-T6, T8, T9, T10). Balances are
 * derived from open ledger lines on every read; nothing stores a running total.
 */
@Service
public class PayoutService {

    private static final String PAYOUT_NOT_FOUND = "Payout not found";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private final SellerPayoutRepository payouts;
    private final PayoutLineRepository payoutLines;
    private final LedgerRepository ledger;
    private final PayoutAccountRepository accounts;
    private final PayoutStoreRepository storeCache;
    private final StoreDirectory stores;
    private final SettingsService settings;
    private final LedgerService ledgerService;
    private final MediaClient media;
    private final PayoutAuditor audit;
    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private final IdGenerator ids;
    private final Clock clock;

    public PayoutService(
            SellerPayoutRepository payouts,
            PayoutLineRepository payoutLines,
            LedgerRepository ledger,
            PayoutAccountRepository accounts,
            PayoutStoreRepository storeCache,
            StoreDirectory stores,
            SettingsService settings,
            LedgerService ledgerService,
            MediaClient media,
            PayoutAuditor audit,
            Outbox outbox,
            PlatformTransactionManager transactionManager,
            IdGenerator ids,
            Clock clock) {
        this.payouts = payouts;
        this.payoutLines = payoutLines;
        this.ledger = ledger;
        this.accounts = accounts;
        this.storeCache = storeCache;
        this.stores = stores;
        this.settings = settings;
        this.ledgerService = ledgerService;
        this.media = media;
        this.audit = audit;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
        this.ids = ids;
        this.clock = clock;
    }

    /** A payout with its order count and, for detail views, its lines ({@code null} otherwise). */
    public record PayoutRecord(SellerPayout payout, long orderCount, List<PayoutLine> lines) {
    }

    public record SellerSummary(
            SettingsState settings,
            PayoutAccount account,
            StoreBalance balance,
            BigDecimal paidOut,
            BigDecimal inProcessing,
            List<PayoutRecord> payouts,
            Instant now) {
    }

    public record BalanceRow(
            UUID storeId,
            String storeName,
            String slug,
            StoreBalance balance,
            PayoutAccount account,
            SellerPayout pendingPayout,
            Instant lastPaidAt,
            BigDecimal totalPaid,
            boolean due,
            boolean canPay,
            String blockedReason) {
    }

    public record BalanceTotals(
            BigDecimal dueNow,
            int dueStores,
            BigDecimal onHold,
            BigDecimal owedBySellers,
            BigDecimal commissionEarned,
            long accountsToVerify,
            int pendingPayouts) {
    }

    public record AdminBalances(
            SettingsState settings, BalanceTotals totals, List<BalanceRow> stores, int page, int limit, int total,
            int totalPages) {
    }

    public record PayoutPage(
            List<PayoutRecord> payouts, BigDecimal paidAllTime, int page, int limit, long total, int totalPages) {
    }

    public record Skipped(UUID storeId, String storeName, String reason) {
    }

    public record RunDueResult(List<PayoutRecord> created, List<Skipped> skipped) {
    }

    /** The transfer the admin already made: a receipt is required, as a data URL on input only. */
    public record PaidInput(String reference, String proofUrl, String note) {
    }

    // ------------------------------------------------------------------ seller

    /** Everything the seller's "Sales & Payouts" screen needs; owner only (A-7). */
    public SellerSummary summary(CurrentUser caller, UUID storeId) {
        return Objects.requireNonNull(transaction.execute(tx -> {
            stores.requireOwned(storeId, caller);
            PlatformSettings current = settings.current();
            Instant now = clock.instant();
            StoreBalance balance = StoreBalance.of(
                    storeId, ledger.findByStoreIdAndStatusOrderByDeliveredAtDesc(storeId, LedgerStatus.PENDING), now);
            PayoutAccount account = accounts.findByStoreId(storeId).orElse(null);
            List<SellerPayout> recent = payouts.findTop50ByStoreIdOrderByCreatedAtDesc(storeId);
            return new SellerSummary(
                    settings.state(current),
                    account,
                    balance,
                    sumAmount(recent, PayoutStatus.PAID),
                    sumAmount(recent, PayoutStatus.PENDING),
                    recent.stream().map(payout -> record(payout, false)).toList(),
                    now);
        }));
    }

    /** One payout with its lines and receipt; the store owner or an admin, otherwise 404 (A-7). */
    public PayoutRecord detail(CurrentUser caller, UUID payoutId) {
        return Objects.requireNonNull(transaction.execute(tx -> {
            SellerPayout payout = payouts.findById(payoutId)
                    .filter(found -> caller.hasRole("ADMIN") || found.getUserId().equals(caller.id()))
                    .orElseThrow(() -> new PlatformException(ErrorCode.PAYOUT_NOT_FOUND, PAYOUT_NOT_FOUND));
            return record(payout, true);
        }));
    }

    // ------------------------------------------------------------------- admin

    public AdminBalances balances(Integer page, Integer limit) {
        Paging paging = Paging.optional(page, limit);
        return Objects.requireNonNull(transaction.execute(tx -> {
            PlatformSettings current = settings.current();
            List<BalanceRow> rows = balanceRows(current, clock.instant());
            List<PayoutAccount> all = accounts.findAll();
            BalanceTotals totals = new BalanceTotals(
                    sum(rows, row -> row.due() ? row.balance().available() : BigDecimal.ZERO),
                    (int) rows.stream().filter(BalanceRow::due).count(),
                    sum(rows, row -> row.balance().onHold().max(BigDecimal.ZERO)),
                    sum(rows, row -> row.balance().available().signum() < 0 ? row.balance().available().negate() : BigDecimal.ZERO),
                    sum(rows, row -> row.balance().commission()),
                    all.stream().filter(account -> account.getStatus() == PayoutAccountStatus.PENDING_VERIFICATION).count(),
                    (int) rows.stream().filter(row -> row.pendingPayout() != null).count());
            return new AdminBalances(settings.state(current), totals, paging.slice(rows), paging.page(),
                    paging.effectiveLimit(rows.size()), rows.size(), paging.totalPages(rows.size()));
        }));
    }

    /** Legacy list semantics: page and limit are clamped, an unknown status or store filter is ignored. */
    public PayoutPage list(String status, String storeId, Integer page, Integer limit) {
        int resolvedPage = Math.max(1, page == null ? 1 : page);
        int resolvedLimit = Math.min(Paging.MAX_LIMIT, Math.max(1, limit == null ? 20 : limit));
        PayoutStatus statusFilter = parseStatus(status);
        UUID storeFilter = parseUuid(storeId);
        return Objects.requireNonNull(transaction.execute(tx -> {
            PageRequest request = PageRequest.of(resolvedPage - 1, resolvedLimit);
            Page<SellerPayout> found;
            if (statusFilter != null && storeFilter != null) {
                found = payouts.findByStatusAndStoreIdOrderByCreatedAtDesc(statusFilter, storeFilter, request);
            } else if (statusFilter != null) {
                found = payouts.findByStatusOrderByCreatedAtDesc(statusFilter, request);
            } else if (storeFilter != null) {
                found = payouts.findByStoreIdOrderByCreatedAtDesc(storeFilter, request);
            } else {
                found = payouts.findAllByOrderByCreatedAtDesc(request);
            }
            return new PayoutPage(
                    found.getContent().stream().map(payout -> record(payout, false)).toList(),
                    payouts.totalAmount(PayoutStatus.PAID),
                    resolvedPage,
                    resolvedLimit,
                    found.getTotalElements(),
                    Math.max(1, found.getTotalPages()));
        }));
    }

    /**
     * Locks the store's ready lines into a PENDING payout (P9-T8). With {@code paid}, the transfer
     * was already sent and is recorded in the same step. Two concurrent requests produce one payout
     * and one {@code 409 PAYOUT_IN_PROGRESS}: ready lines are locked FOR UPDATE and the partial
     * unique index on active lines is the last guard (BR-24).
     */
    public PayoutRecord create(CurrentUser admin, UUID storeId, PaidInput paid) {
        if (storeId == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid payout request", Map.of("storeId", "is required"));
        }
        PaidInput receipt = paid == null ? null : validatePaid(paid);
        PayoutStore store = Objects.requireNonNull(transaction.execute(tx -> {
            PayoutStore found = stores.require(storeId);
            if (receipt != null) {
                precheck(storeId, clock.instant());
            }
            return found;
        }));
        String proofUrl = receipt == null ? null : media.storeDocument(admin.id(), receipt.proofUrl(), "proofUrl");
        return Objects.requireNonNull(transaction.execute(tx -> {
            Instant now = clock.instant();
            SellerPayout payout = lockAndCreate(admin, store, now);
            if (receipt != null) {
                pay(admin, payout, receipt, proofUrl, now);
            }
            return record(payout, true);
        }));
    }

    /**
     * Creates payouts for every due store (verified account, nothing in flight, ready balance at or
     * above the minimum). Payouts are only created on the scheduled payout day in Phnom Penh
     * (P9-T10, Q-81); {@code dryRun} returns what would be created without writing anything.
     */
    public RunDueResult runDue(CurrentUser admin, boolean dryRun) {
        Instant now = clock.instant();
        PlatformSettings current = Objects.requireNonNull(transaction.execute(tx -> settings.current()));
        LocalDate today = PayoutTime.today(clock);
        boolean payDay = PayoutSchedule.isPayoutDay(current.getPayoutSchedule(), current.getPayoutWeekday(), today);
        LocalDate next = PayoutSchedule.nextPayoutDate(current.getPayoutSchedule(), current.getPayoutWeekday(), today.plusDays(1));
        List<BalanceRow> due = Objects.requireNonNull(transaction.execute(tx -> balanceRows(current, now)))
                .stream().filter(BalanceRow::due).toList();
        List<PayoutRecord> created = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        for (BalanceRow row : due) {
            if (!payDay) {
                skipped.add(new Skipped(row.storeId(), row.storeName(),
                        "Not a scheduled payout day; the next one is " + next));
            } else if (dryRun) {
                created.add(preview(admin, row, current, now));
            } else {
                try {
                    created.add(Objects.requireNonNull(transaction.execute(tx ->
                            record(lockAndCreate(admin, stores.require(row.storeId()), clock.instant()), true))));
                } catch (PlatformException failed) {
                    skipped.add(new Skipped(row.storeId(), row.storeName(), failed.getMessage()));
                }
            }
        }
        return new RunDueResult(created, skipped);
    }

    /** Records the transfer (P9-T9); the receipt is stored by media-service and only its URL kept. */
    public PayoutRecord markPaid(CurrentUser admin, UUID payoutId, PaidInput input) {
        PaidInput receipt = validatePaid(input);
        transaction.executeWithoutResult(tx -> requirePending(payouts.findById(payoutId).orElse(null)));
        String proofUrl = media.storeDocument(admin.id(), receipt.proofUrl(), "proofUrl");
        return Objects.requireNonNull(transaction.execute(tx -> {
            SellerPayout payout = requirePending(payouts.findByIdForUpdate(payoutId).orElse(null));
            pay(admin, payout, receipt, proofUrl, clock.instant());
            return record(payout, true);
        }));
    }

    /** Cancels a PENDING payout and releases its lines back to the open ledger (BR-25). */
    public PayoutRecord cancel(CurrentUser admin, UUID payoutId, String rawReason) {
        String reason = DataUrls.trimToNull(rawReason);
        if (reason == null || reason.length() < 3 || reason.length() > 500) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid cancellation",
                    Map.of("reason", "must be 3-500 characters"));
        }
        return Objects.requireNonNull(transaction.execute(tx -> {
            SellerPayout payout = requirePending(payouts.findByIdForUpdate(payoutId).orElse(null));
            Instant now = clock.instant();
            payout.cancel(reason, now);
            List<PayoutLine> lines = payoutLines.findByPayoutIdOrderByDeliveredAtDesc(payout.getId());
            List<UUID> orderIds = new ArrayList<>();
            for (PayoutLine line : lines) {
                if (line.getStatus() == PayoutLineStatus.ACTIVE) {
                    line.release();
                    orderIds.add(line.getOrderId());
                }
            }
            List<LedgerEntry> locked = ledger.findByStoreIdAndOrderIdIn(payout.getStoreId(), orderIds).stream()
                    .filter(entry -> entry.getStatus() == LedgerStatus.IN_PAYOUT)
                    .toList();
            ledgerService.reopen(locked, settings.current(), now);
            outbox.append(new OutboxMessage(PayoutEvents.AGGREGATE, payout.getId(), PayoutEvents.CANCELLED,
                    new PayoutEvents.PayoutCancelledData(payout.getId(), payout.getStoreId(), reason),
                    "payout:" + payout.getId() + ":cancelled"));
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("storeId", payout.getStoreId().toString());
            detail.put("reason", reason);
            detail.put("releasedLines", orderIds.size());
            audit.record(admin.id(), "PAYOUT_CANCELLED", payout.getId(), detail);
            return record(payout, false);
        }));
    }

    // ---------------------------------------------------------------- internals

    private SellerPayout lockAndCreate(CurrentUser admin, PayoutStore store, Instant now) {
        UUID storeId = store.getStoreId();
        PayoutAccount account = requireVerifiedAccount(storeId);
        List<LedgerEntry> ready = ledger.lockReady(storeId, LedgerStatus.PENDING, now);
        if (payouts.existsByStoreIdAndStatus(storeId, PayoutStatus.PENDING)) {
            throw inProgress();
        }
        BigDecimal available = requirePayable(ready);
        PlatformSettings current = settings.current();
        SellerPayout payout = new SellerPayout(
                ids.nextId(), payoutNumber(now), storeId, store.getName(), store.getOwnerUserId(),
                terms(available, ready, current, account), admin.id(), now);
        payouts.save(payout);
        List<PayoutLine> lines = new ArrayList<>();
        for (LedgerEntry entry : ready) {
            lines.add(new PayoutLine(ids.nextId(), payout.getId(), entry));
            entry.lockInto(LedgerStatus.IN_PAYOUT, now);
        }
        try {
            payouts.flush();
            payoutLines.saveAllAndFlush(lines);
        } catch (DataIntegrityViolationException clash) {
            throw inProgress();
        }
        outbox.append(new OutboxMessage(PayoutEvents.AGGREGATE, payout.getId(), PayoutEvents.CREATED,
                new PayoutEvents.PayoutCreatedData(payout.getId(), storeId, available, lines.size()),
                "payout:" + payout.getId() + ":created"));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("storeId", storeId.toString());
        detail.put("amount", available.toPlainString());
        detail.put("lines", lines.size());
        audit.record(admin.id(), "PAYOUT_CREATED", payout.getId(), detail);
        return payout;
    }

    /** The same checks as creation, without locks, so a receipt is not uploaded for a payout that cannot exist. */
    private void precheck(UUID storeId, Instant now) {
        requireVerifiedAccount(storeId);
        if (payouts.existsByStoreIdAndStatus(storeId, PayoutStatus.PENDING)) {
            throw inProgress();
        }
        requirePayable(StoreBalance.of(storeId,
                ledger.findByStoreIdAndStatusOrderByDeliveredAtDesc(storeId, LedgerStatus.PENDING), now).availableLines());
    }

    private PayoutAccount requireVerifiedAccount(UUID storeId) {
        PayoutAccount account = accounts.findByStoreId(storeId).orElseThrow(() -> new PlatformException(
                ErrorCode.NO_PAYOUT_ACCOUNT, "This seller has not added a payout account yet"));
        if (account.getStatus() != PayoutAccountStatus.VERIFIED) {
            throw new PlatformException(ErrorCode.PAYOUT_ACCOUNT_UNVERIFIED,
                    "Verify the seller’s payout account before paying it");
        }
        return account;
    }

    private static BigDecimal requirePayable(List<LedgerEntry> ready) {
        BigDecimal available = ready.stream().map(LedgerEntry::getNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (available.signum() <= 0 || ready.isEmpty()) {
            throw new PlatformException(ErrorCode.NOTHING_TO_PAY, available.signum() < 0
                    ? "The seller owes more commission than they have earned"
                    : "Nothing is ready to pay for this store");
        }
        return available;
    }

    private static SellerPayout.Terms terms(
            BigDecimal available, List<LedgerEntry> lines, PlatformSettings current, PayoutAccount account) {
        BigDecimal grossSales = lines.stream()
                .map(line -> line.getGross().subtract(line.getRefunded()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal commission = lines.stream().map(LedgerEntry::getCommission).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SellerPayout.Terms(available, current.getCommissionRate(), grossSales, commission, account.snapshot());
    }

    private void pay(CurrentUser admin, SellerPayout payout, PaidInput receipt, String proofUrl, Instant now) {
        payout.markPaid(admin.id(), receipt.reference(), proofUrl, receipt.note(), now);
        List<UUID> orderIds = payoutLines.findByPayoutIdOrderByDeliveredAtDesc(payout.getId()).stream()
                .filter(line -> line.getStatus() == PayoutLineStatus.ACTIVE)
                .map(PayoutLine::getOrderId)
                .toList();
        for (LedgerEntry entry : ledger.findByStoreIdAndOrderIdIn(payout.getStoreId(), orderIds)) {
            entry.lockInto(LedgerStatus.PAID, now);
        }
        outbox.append(new OutboxMessage(PayoutEvents.AGGREGATE, payout.getId(), PayoutEvents.PAID,
                new PayoutEvents.PayoutPaidData(payout.getId(), payout.getStoreId(), payout.getAmount(),
                        payout.getReference(), now),
                "payout:" + payout.getId() + ":paid"));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("storeId", payout.getStoreId().toString());
        detail.put("amount", payout.getAmount().toPlainString());
        if (payout.getReference() != null) {
            detail.put("reference", payout.getReference());
        }
        audit.record(admin.id(), "PAYOUT_PAID", payout.getId(), detail);
    }

    private static SellerPayout requirePending(SellerPayout payout) {
        if (payout == null) {
            throw new PlatformException(ErrorCode.PAYOUT_NOT_FOUND, PAYOUT_NOT_FOUND);
        }
        if (payout.getStatus() != PayoutStatus.PENDING) {
            throw new PlatformException(ErrorCode.PAYOUT_NOT_PENDING,
                    "This payout is already " + payout.getStatus().name().toLowerCase(Locale.ROOT));
        }
        return payout;
    }

    private static PaidInput validatePaid(PaidInput input) {
        Map<String, String> errors = new LinkedHashMap<>();
        String reference = DataUrls.trimToNull(input.reference());
        String note = DataUrls.trimToNull(input.note());
        if (reference != null && reference.length() > 120) {
            errors.put("reference", "must be at most 120 characters");
        }
        if (!DataUrls.isReceipt(input.proofUrl())) {
            errors.put("proofUrl", "Upload the receipt as an image or PDF up to 5 MB");
        }
        if (note != null && note.length() > 500) {
            errors.put("note", "must be at most 500 characters");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid payment record", errors);
        }
        return new PaidInput(reference, input.proofUrl(), note);
    }

    private List<BalanceRow> balanceRows(PlatformSettings current, Instant now) {
        Map<UUID, List<LedgerEntry>> open = ledger.findByStatus(LedgerStatus.PENDING).stream()
                .collect(Collectors.groupingBy(LedgerEntry::getStoreId));
        Map<UUID, PayoutAccount> accountByStore = accounts.findAll().stream()
                .collect(Collectors.toMap(PayoutAccount::getStoreId, Function.identity()));
        Map<UUID, PaidTotal> paidByStore = payouts.paidTotals(PayoutStatus.PAID).stream()
                .collect(Collectors.toMap(PaidTotal::getStoreId, Function.identity()));
        Map<UUID, SellerPayout> pendingByStore = payouts.findByStatus(PayoutStatus.PENDING).stream()
                .collect(Collectors.toMap(SellerPayout::getStoreId, Function.identity(), (first, second) -> first));
        Set<UUID> storeIds = new LinkedHashSet<>(open.keySet());
        storeIds.addAll(accountByStore.keySet());
        storeIds.addAll(paidByStore.keySet());
        storeIds.addAll(pendingByStore.keySet());
        Map<UUID, PayoutStore> names = storeCache.findAllById(storeIds).stream()
                .collect(Collectors.toMap(PayoutStore::getStoreId, Function.identity()));
        List<BalanceRow> rows = new ArrayList<>();
        for (UUID storeId : storeIds) {
            StoreBalance balance = StoreBalance.of(storeId, open.getOrDefault(storeId, List.of()), now);
            PayoutAccount account = accountByStore.get(storeId);
            SellerPayout inFlight = pendingByStore.get(storeId);
            PaidTotal paid = paidByStore.get(storeId);
            boolean verified = account != null && account.getStatus() == PayoutAccountStatus.VERIFIED;
            boolean canPay = inFlight == null && verified && balance.available().signum() > 0;
            boolean due = canPay && balance.available().compareTo(current.getMinimumPayout()) >= 0;
            PayoutStore store = names.get(storeId);
            rows.add(new BalanceRow(
                    storeId,
                    store == null ? "Deleted store" : store.getName(),
                    store == null ? null : store.getSlug(),
                    balance,
                    account,
                    inFlight,
                    paid == null ? null : paid.getLastPaidAt(),
                    paid == null ? BigDecimal.ZERO.setScale(2) : paid.getTotalPaid(),
                    due,
                    canPay,
                    blockedReason(inFlight, account, balance)));
        }
        rows.sort(Comparator.comparing(BalanceRow::due).reversed()
                .thenComparing(row -> row.balance().available(), Comparator.reverseOrder()));
        return rows;
    }

    private static String blockedReason(SellerPayout inFlight, PayoutAccount account, StoreBalance balance) {
        if (inFlight != null) {
            return "A payout is already in progress";
        }
        if (account == null) {
            return "No payout account yet";
        }
        if (account.getStatus() != PayoutAccountStatus.VERIFIED) {
            return "Payout account not verified";
        }
        if (balance.available().signum() < 0) {
            return "Seller owes commission";
        }
        return balance.available().signum() == 0 ? "Nothing ready to pay" : null;
    }

    private PayoutRecord preview(CurrentUser admin, BalanceRow row, PlatformSettings current, Instant now) {
        List<LedgerEntry> ready = row.balance().availableLines();
        SellerPayout draft = new SellerPayout(null, null, row.storeId(), row.storeName(),
                storeCache.findById(row.storeId()).map(PayoutStore::getOwnerUserId).orElse(null),
                terms(row.balance().available(), ready, current, row.account()), admin.id(), now);
        List<PayoutLine> lines = ready.stream().map(entry -> new PayoutLine(null, null, entry)).toList();
        return new PayoutRecord(draft, lines.size(), lines);
    }

    private PayoutRecord record(SellerPayout payout, boolean withLines) {
        List<PayoutLine> lines = withLines ? payoutLines.findByPayoutIdOrderByDeliveredAtDesc(payout.getId()) : null;
        long count = lines != null ? lines.size() : payoutLines.countByPayoutId(payout.getId());
        return new PayoutRecord(payout, count, lines);
    }

    private static String payoutNumber(Instant now) {
        byte[] random = new byte[3];
        RANDOM.nextBytes(random);
        return "PO-" + LocalDate.ofInstant(now, PayoutTime.ZONE).format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + HEX.formatHex(random);
    }

    private static PlatformException inProgress() {
        return new PlatformException(ErrorCode.PAYOUT_IN_PROGRESS, "This store already has a payout in progress");
    }

    private static BigDecimal sumAmount(List<SellerPayout> list, PayoutStatus status) {
        return list.stream()
                .filter(payout -> payout.getStatus() == status)
                .map(SellerPayout::getAmount)
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    private static BigDecimal sum(List<BalanceRow> rows, Function<BalanceRow, BigDecimal> pick) {
        return rows.stream().map(pick).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    private static PayoutStatus parseStatus(String status) {
        for (PayoutStatus candidate : PayoutStatus.values()) {
            if (candidate.name().equals(status)) {
                return candidate;
            }
        }
        return null;
    }

    private static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
