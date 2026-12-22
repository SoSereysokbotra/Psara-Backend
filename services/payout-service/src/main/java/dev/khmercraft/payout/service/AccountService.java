package dev.khmercraft.payout.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.payout.client.MediaClient;
import dev.khmercraft.payout.domain.PayoutAccount;
import dev.khmercraft.payout.domain.PayoutAccountStatus;
import dev.khmercraft.payout.domain.PayoutMethod;
import dev.khmercraft.payout.domain.PayoutStore;
import dev.khmercraft.payout.repo.PayoutAccountRepository;
import dev.khmercraft.payout.repo.PayoutStoreRepository;
import dev.khmercraft.security.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Seller payout accounts (P9-T7) and the admin verification queue. */
@Service
public class AccountService {

    private static final Pattern ACCOUNT_NUMBER = Pattern.compile("^[0-9 -]+$");
    private static final String NOT_FOUND = "Payout account not found";

    private final PayoutAccountRepository accounts;
    private final PayoutStoreRepository storeCache;
    private final StoreDirectory stores;
    private final MediaClient media;
    private final PayoutAuditor audit;
    private final TransactionTemplate transaction;
    private final IdGenerator ids;
    private final Clock clock;

    public AccountService(
            PayoutAccountRepository accounts,
            PayoutStoreRepository storeCache,
            StoreDirectory stores,
            MediaClient media,
            PayoutAuditor audit,
            PlatformTransactionManager transactionManager,
            IdGenerator ids,
            Clock clock) {
        this.accounts = accounts;
        this.storeCache = storeCache;
        this.stores = stores;
        this.media = media;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactionManager);
        this.ids = ids;
        this.clock = clock;
    }

    public record AccountInput(
            String method, String bankName, String accountName, String accountNumber, String phone, String khqrImage) {
    }

    /** An account in the admin queue with the store it pays. */
    public record AccountListing(PayoutAccount account, String storeName, String storeSlug) {
    }

    /**
     * Creates or replaces the store's payout account; any save resets it to
     * {@code PENDING_VERIFICATION} (P9-T7). A KHQR data URL is stored by media-service and only
     * its URL is kept (A-15).
     */
    public PayoutAccount save(CurrentUser caller, UUID storeId, AccountInput input) {
        Map<String, String> errors = new LinkedHashMap<>();
        PayoutMethod method = parseMethod(input.method(), errors);
        String bankName = DataUrls.trimToNull(input.bankName());
        String accountName = DataUrls.trimToNull(input.accountName());
        String accountNumber = DataUrls.trimToNull(input.accountNumber());
        String phone = DataUrls.trimToNull(input.phone());
        if (bankName != null && bankName.length() > 80) {
            errors.put("bankName", "must be at most 80 characters");
        } else if (method == PayoutMethod.OTHER_BANK && bankName == null) {
            errors.put("bankName", "Required for other banks");
        }
        if (accountName == null || accountName.length() < 2 || accountName.length() > 120) {
            errors.put("accountName", "must be 2-120 characters");
        }
        if (accountNumber == null || accountNumber.length() < 4 || accountNumber.length() > 40
                || !ACCOUNT_NUMBER.matcher(accountNumber).matches()) {
            errors.put("accountNumber", "must be 4-40 digits, spaces or dashes");
        }
        if (phone != null && phone.length() > 30) {
            errors.put("phone", "must be at most 30 characters");
        }
        String khqr = input.khqrImage();
        boolean khqrUpload = khqr != null && khqr.startsWith("data:");
        if (khqrUpload && !DataUrls.isImage(khqr)) {
            errors.put("khqrImage", "must be a PNG, JPG or WebP image up to 5 MB");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid payout account", errors);
        }
        PayoutStore store = Objects.requireNonNull(transaction.execute(tx -> stores.requireOwned(storeId, caller)));
        String uploadedKhqr = khqrUpload ? media.store(caller.id(), khqr, "khqrImage") : null;
        return Objects.requireNonNull(transaction.execute(tx -> {
            Instant now = clock.instant();
            PayoutAccount account = accounts.findByStoreId(store.getStoreId())
                    .orElseGet(() -> new PayoutAccount(ids.nextId(), store.getStoreId(), now));
            String khqrUrl = uploadedKhqr != null ? uploadedKhqr : keptKhqr(account, khqr);
            account.update(caller.id(), method, bankName, accountName, accountNumber, phone, khqrUrl, now);
            return accounts.saveAndFlush(account);
        }));
    }

    /** Admin decision on an account; a rejection must say what to fix. */
    public PayoutAccount review(CurrentUser admin, UUID accountId, String status, String rawReason) {
        Map<String, String> errors = new LinkedHashMap<>();
        PayoutAccountStatus decision = null;
        if ("VERIFIED".equals(status) || "REJECTED".equals(status)) {
            decision = PayoutAccountStatus.valueOf(status);
        } else {
            errors.put("status", "must be VERIFIED or REJECTED");
        }
        String reason = DataUrls.trimToNull(rawReason);
        if (reason != null && reason.length() > 500) {
            errors.put("reason", "must be at most 500 characters");
        } else if (decision == PayoutAccountStatus.REJECTED && reason == null) {
            errors.put("reason", "Tell the seller what to fix");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid account review", errors);
        }
        PayoutAccountStatus verdict = decision;
        return Objects.requireNonNull(transaction.execute(tx -> {
            PayoutAccount account = accounts.findById(accountId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, NOT_FOUND));
            account.review(verdict, admin.id(), reason, clock.instant());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("storeId", account.getStoreId().toString());
            detail.put("status", verdict.name());
            if (reason != null) {
                detail.put("reason", reason);
            }
            audit.record(admin.id(), "ACCOUNT_REVIEWED", account.getId(), detail);
            return accounts.saveAndFlush(account);
        }));
    }

    /** The admin queue, newest change first; {@code status} null or {@code ALL} lists every account. */
    public List<AccountListing> list(String status, Integer page, Integer limit) {
        PayoutAccountStatus filter = null;
        if (status != null && !"ALL".equals(status)) {
            try {
                filter = PayoutAccountStatus.valueOf(status);
            } catch (IllegalArgumentException unknown) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid account filter",
                        Map.of("status", "must be ALL, PENDING_VERIFICATION, VERIFIED or REJECTED"));
            }
        }
        Paging paging = Paging.optional(page, limit);
        PayoutAccountStatus wanted = filter;
        return Objects.requireNonNull(transaction.execute(tx -> {
            List<PayoutAccount> found = wanted == null
                    ? accounts.findAllByOrderByUpdatedAtDesc()
                    : accounts.findByStatusOrderByUpdatedAtDesc(wanted);
            List<PayoutAccount> pageRows = paging.slice(found);
            Map<UUID, PayoutStore> byId = storeCache.findAllById(pageRows.stream().map(PayoutAccount::getStoreId).toList())
                    .stream().collect(Collectors.toMap(PayoutStore::getStoreId, Function.identity()));
            return pageRows.stream().map(account -> {
                PayoutStore store = byId.get(account.getStoreId());
                return new AccountListing(account,
                        store == null ? "Deleted store" : store.getName(),
                        store == null ? null : store.getSlug());
            }).toList();
        }));
    }

    private static PayoutMethod parseMethod(String method, Map<String, String> errors) {
        if (method != null) {
            for (PayoutMethod candidate : PayoutMethod.values()) {
                if (candidate.name().equals(method)) {
                    return candidate;
                }
            }
        }
        errors.put("method", "must be one of ABA, ACLEDA, WING, OTHER_BANK");
        return null;
    }

    /** Absent keeps the stored image; echoing the stored URL keeps it; anything else is invalid. */
    private static String keptKhqr(PayoutAccount account, String submitted) {
        String current = account.getKhqrImageUrl();
        if (submitted == null || submitted.equals(current)) {
            return current;
        }
        throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid payout account",
                Map.of("khqrImage", "must be a PNG, JPG or WebP image up to 5 MB"));
    }
}
