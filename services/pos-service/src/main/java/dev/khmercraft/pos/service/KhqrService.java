package dev.khmercraft.pos.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.pos.client.PaymentClient;
import dev.khmercraft.pos.client.PaymentClient.KhqrTransaction;
import dev.khmercraft.pos.client.PaymentClient.NewTransaction;
import dev.khmercraft.pos.client.StoreClient.StoreSummary;
import dev.khmercraft.pos.domain.KhqrMode;
import dev.khmercraft.pos.domain.KhqrPayload;
import dev.khmercraft.pos.domain.PosKhqrSettings;
import dev.khmercraft.pos.domain.PosNumbers;
import dev.khmercraft.pos.repo.PosKhqrSettingsRepository;
import dev.khmercraft.pos.repo.PosOrderRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * POS KHQR (§20.10, P11-T10). With the store's own Bakong account the QR is built here and the money goes
 * straight to the seller, so only the cashier can see it arrive; without one, payment-service asks PayWay.
 * The transaction itself is kept by payment-service (§5.12). No QR image is returned (A-15): the client
 * renders {@code qrString}.
 */
@Service
public class KhqrService {

    /** A Bakong KHQR stays valid, but the POS expires the screen so an old QR is not shown to the next customer. */
    static final Duration BAKONG_SCREEN_LIFETIME = Duration.ofMinutes(15);
    static final String MANUAL = "MANUAL";
    static final String SIMULATED = "SIMULATED";
    private static final int ACCOUNT_MAX = 48;
    private static final int MERCHANT_MAX = 25;
    private static final int CITY_MAX = 15;

    private final PosKhqrSettingsRepository settings;
    private final PosOrderRepository orders;
    private final PaymentClient payments;
    private final SaleCompletion completion;
    private final PosStores stores;
    private final PosNumbers numbers;
    private final Clock clock;
    private final boolean paywayAvailable;
    private final TransactionTemplate transaction;

    public KhqrService(PosKhqrSettingsRepository settings, PosOrderRepository orders, PaymentClient payments,
            SaleCompletion completion, PosStores stores, PosNumbers numbers, Clock clock,
            @Value("${khmercraft.pos.payway-available:false}") boolean paywayAvailable,
            PlatformTransactionManager transactionManager) {
        this.settings = settings;
        this.orders = orders;
        this.payments = payments;
        this.completion = completion;
        this.stores = stores;
        this.numbers = numbers;
        this.clock = clock;
        this.paywayAvailable = paywayAvailable;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record SettingsView(
            String bakongAccountId, String merchantName, String city, boolean configured, boolean paywayAvailable) {
    }

    public record SettingsInput(String bakongAccountId, String merchantName, String city) {
    }

    public record GenerateInput(BigDecimal amount, String customerName, String customerPhone) {
    }

    /** A QR to show; {@code payTo} and {@code merchantName} only for a Bakong QR. */
    public record Issued(KhqrTransaction transaction, UUID storeId, String storeName, String payTo, String merchantName) {
    }

    /** {@code manual}: a Bakong transfer can only be confirmed by the cashier (legacy). */
    public record Check(String tranId, String status, boolean paid, boolean manual) {
    }

    public SettingsView settings(CurrentUser caller, UUID storeId) {
        StoreSummary store = stores.owned(caller, storeId);
        return view(store, settings.findById(storeId));
    }

    /** An empty {@code bakongAccountId} removes the account (legacy). */
    public SettingsView updateSettings(CurrentUser caller, UUID storeId, SettingsInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        Problems problems = new Problems();
        String account = problems.text("bakongAccountId", input.bakongAccountId(), ACCOUNT_MAX);
        if (account != null && !KhqrPayload.BAKONG_ACCOUNT.matcher(account).matches()) {
            problems.add("bakongAccountId", "Use your Bakong account ID, like sokdara@aba");
        }
        String merchant = Problems.trimToNull(input.merchantName());
        if (merchant == null) {
            problems.add("merchantName", "Enter the name customers will see");
        } else if (merchant.length() > MERCHANT_MAX) {
            problems.add("merchantName", "must be at most " + MERCHANT_MAX + " characters");
        }
        String city = problems.text("city", input.city(), CITY_MAX);
        problems.throwIfAny();
        Optional<PosKhqrSettings> saved = transaction.execute(tx -> {
            if (account == null) {
                settings.deleteById(storeId);
                return Optional.<PosKhqrSettings>empty();
            }
            PosKhqrSettings current = settings.findById(storeId).orElseGet(() -> new PosKhqrSettings(storeId));
            current.set(account.toLowerCase(Locale.ROOT), merchant, city, caller.id(), clock.instant());
            return Optional.of(settings.save(current));
        });
        return view(store, saved);
    }

    public Issued generate(CurrentUser caller, UUID storeId, GenerateInput input) {
        StoreSummary store = stores.owned(caller, storeId);
        if (input.amount() == null || input.amount().signum() <= 0) {
            throw new PlatformException(ErrorCode.INVALID_AMOUNT, "Invalid amount for POS KHQR payment");
        }
        return issue(store, input.amount().setScale(2, RoundingMode.HALF_UP), input.customerName(), input.customerPhone());
    }

    /** {@code 409 KHQR_NOT_SET_UP} when the store has no Bakong account and PayWay is off. */
    Issued issue(StoreSummary store, BigDecimal amount, String customerName, String customerPhone) {
        Optional<PosKhqrSettings> bakong = settings.findById(store.id());
        String customer = Problems.trimToNull(customerName);
        String phone = Problems.trimToNull(customerPhone);
        if (bakong.isPresent()) {
            PosKhqrSettings account = bakong.get();
            String tranId = numbers.nextSaleNumber();
            Instant now = clock.instant();
            String qr = KhqrPayload.build(new KhqrPayload.Request(account.getBakongAccountId(), account.getMerchantName(),
                    account.getCity(), amount, tranId, store.name()), now.toEpochMilli());
            KhqrTransaction created = payments.create(new NewTransaction(store.id(), KhqrMode.BAKONG, tranId, amount, qr,
                    now.plus(BAKONG_SCREEN_LIFETIME), "In-Store POS Sale", customer, phone));
            return new Issued(created, store.id(), store.name(), account.getBakongAccountId(), account.getMerchantName());
        }
        KhqrTransaction created = payments.create(new NewTransaction(store.id(), KhqrMode.PAYWAY, null, amount, null, null,
                "In-Store POS Sale", customer, phone));
        return new Issued(created, store.id(), store.name(), null, null);
    }

    /** The status; a paid KHQR completes the sale that waits for it (POS-4). */
    public Check check(CurrentUser caller, UUID storeId, String tranId) {
        stores.owned(caller, storeId);
        KhqrTransaction found = payments.find(storeId, tranId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "KHQR transaction not found"));
        if (found.paid()) {
            completePendingSale(tranId);
        }
        return new Check(found.tranId(), found.status(), found.paid(), found.mode() == KhqrMode.BAKONG && !found.paid());
    }

    /** Dev only (POS-12): marks the KHQR paid as if the customer had paid, and completes its sale. */
    public Check simulate(CurrentUser caller, UUID storeId, String tranId) {
        stores.owned(caller, storeId);
        KhqrTransaction paid = payments.confirm(storeId, tranId, SIMULATED)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "KHQR transaction not found"));
        completePendingSale(tranId);
        return new Check(paid.tranId(), paid.status(), paid.paid(), false);
    }

    Optional<KhqrTransaction> find(UUID storeId, String tranId) {
        return payments.find(storeId, tranId);
    }

    KhqrTransaction confirmManually(UUID storeId, String tranId) {
        return payments.confirm(storeId, tranId, MANUAL)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "KHQR transaction not found"));
    }

    private void completePendingSale(String tranId) {
        orders.findByKhqrTranId(tranId).ifPresent(order -> completion.completeQuietly(order.getId()));
    }

    private SettingsView view(StoreSummary store, Optional<PosKhqrSettings> saved) {
        String fallbackName = store.name() == null ? "" : store.name().substring(0, Math.min(MERCHANT_MAX, store.name().length()));
        return saved.map(account -> new SettingsView(account.getBakongAccountId(), account.getMerchantName(),
                        account.getCity() == null ? "" : account.getCity(), true, paywayAvailable))
                .orElseGet(() -> new SettingsView("", fallbackName, "", false, paywayAvailable));
    }
}
