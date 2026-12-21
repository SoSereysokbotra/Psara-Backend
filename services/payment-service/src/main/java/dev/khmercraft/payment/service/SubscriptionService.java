package dev.khmercraft.payment.service;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.payment.domain.PlanPrice;
import dev.khmercraft.payment.domain.StoreSubscription;
import dev.khmercraft.payment.domain.SubscriptionPayment;
import dev.khmercraft.payment.domain.SubscriptionPaymentStatus;
import dev.khmercraft.payment.domain.SubscriptionPlan;
import dev.khmercraft.payment.domain.PaywayTransaction;
import dev.khmercraft.payment.payway.PaywayClient;
import dev.khmercraft.payment.payway.PaywayClient.CheckOutcome;
import dev.khmercraft.payment.payway.PaywayClient.CheckResult;
import dev.khmercraft.payment.payway.PaywayClient.ItemLine;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseRequest;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseResult;
import dev.khmercraft.payment.payway.PaywayTranIdGenerator;
import dev.khmercraft.payment.repo.PaywayTransactionRepository;
import dev.khmercraft.payment.repo.PlanPriceRepository;
import dev.khmercraft.payment.repo.StoreSubscriptionRepository;
import dev.khmercraft.payment.repo.SubscriptionPaymentRepository;
import dev.khmercraft.payment.service.StorePaymentClient.StoreSummary;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Seller subscription checkout, read-time entitlement (BR-31), and billing history (P6-T10..T14). */
@Service
public class SubscriptionService {

    private static final int DEFAULT_PERIOD_DAYS = 30;

    private final PlanPriceRepository planPrices;
    private final StoreSubscriptionRepository storeSubscriptions;
    private final SubscriptionPaymentRepository subscriptionPayments;
    private final PaywayTransactionRepository paywayTransactions;
    private final StorePaymentClient storeClient;
    private final PaywayClient paywayClient;
    private final PaywayTranIdGenerator tranIdGenerator;
    private final PaymentApplicationService paymentService;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;

    public SubscriptionService(
            PlanPriceRepository planPrices,
            StoreSubscriptionRepository storeSubscriptions,
            SubscriptionPaymentRepository subscriptionPayments,
            PaywayTransactionRepository paywayTransactions,
            StorePaymentClient storeClient,
            PaywayClient paywayClient,
            PaywayTranIdGenerator tranIdGenerator,
            PaymentApplicationService paymentService,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.planPrices = planPrices;
        this.storeSubscriptions = storeSubscriptions;
        this.subscriptionPayments = subscriptionPayments;
        this.paywayTransactions = paywayTransactions;
        this.storeClient = storeClient;
        this.paywayClient = paywayClient;
        this.tranIdGenerator = tranIdGenerator;
        this.paymentService = paymentService;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public record PlanCatalogueEntry(
            SubscriptionPlan plan,
            String label,
            BigDecimal amount,
            String currency,
            int periodDays) {
    }

    public record SubscriptionCheckoutResult(
            String tranId,
            BigDecimal amount,
            String currency,
            String qrImage,
            String qrString,
            String deeplink,
            Instant expiresAt,
            UUID paymentId,
            UUID storeId,
            SubscriptionPlan plan,
            String planLabel,
            int periodDays) {
    }

    public record StoreSubscriptionView(
            UUID storeId,
            String storeName,
            SubscriptionPlan plan,
            SubscriptionPlan effectivePlan,
            Instant expiresAt,
            boolean active,
            Map<String, BigDecimal> prices,
            int periodDays) {
    }

    public record SubscriptionPaymentStatusView(
            SubscriptionPaymentStatus status,
            SubscriptionPlan plan,
            Instant paidAt) {
    }

    public List<PlanCatalogueEntry> listPlans() {
        return readTransaction.execute(tx -> planPrices.findByActiveTrueOrderByAmountAsc().stream()
                .map(p -> new PlanCatalogueEntry(
                        p.getPlan(), p.getPlan().label(), p.getAmount(), "USD", p.getPeriodDays()))
                .toList());
    }

    public SubscriptionCheckoutResult checkout(CurrentUser caller, UUID storeId, SubscriptionPlan plan) {
        StoreSummary store = requireOwnedStore(caller, storeId);
        if (plan == null || plan == SubscriptionPlan.STARTER) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Paid plan (STANDARD or PREMIUM) is required");
        }
        PlanPrice price = readTransaction.execute(tx -> planPrices.findById(plan)
                .filter(PlanPrice::isActive)
                .orElseThrow(() -> new PlatformException(ErrorCode.VALIDATION_ERROR, "Unknown subscription plan")));

        String tranId = tranIdGenerator.nextTranId();
        PurchaseResult purchase = paywayClient.purchase(new PurchaseRequest(
                tranId,
                price.getAmount(),
                List.of(new ItemLine("Psara " + plan.label() + " Plan", 1, price.getAmount())),
                store.name(),
                "",
                null,
                null));

        UUID paymentId = Objects.requireNonNull(transaction.execute(tx -> {
            Instant now = clock.instant();
            StoreSubscription sub = storeSubscriptions.findByStoreIdForUpdate(storeId).orElseGet(() -> {
                StoreSubscription created = new StoreSubscription();
                created.setStoreId(storeId);
                created.setPlan(SubscriptionPlan.STARTER);
                created.setUpdatedAt(now);
                return created;
            });
            sub.setStoreName(store.name());
            sub.setUpdatedAt(now);
            storeSubscriptions.save(sub);

            UUID id = ids.nextId();
            SubscriptionPayment payment = new SubscriptionPayment();
            payment.setId(id);
            payment.setStoreId(storeId);
            payment.setUserId(caller.id());
            payment.setPlan(plan);
            payment.setAmount(price.getAmount());
            payment.setCurrency("USD");
            payment.setStatus(SubscriptionPaymentStatus.PENDING);
            payment.setTranId(tranId);
            payment.setCreatedAt(now);
            payment.setUpdatedAt(now);
            subscriptionPayments.save(payment);

            PaywayTransaction paywayTx = new PaywayTransaction();
            paywayTx.setId(ids.nextId());
            paywayTx.setTranId(tranId);
            paywayTx.setSubscriptionPaymentId(id);
            paywayTx.setAmount(price.getAmount());
            paywayTx.setCurrency("USD");
            paywayTx.setStatus("PENDING");
            paywayTx.setCreatedAt(now);
            paywayTransactions.save(paywayTx);

            return id;
        }));

        return new SubscriptionCheckoutResult(
                tranId,
                price.getAmount(),
                "USD",
                purchase.qrImage(),
                purchase.qrString(),
                purchase.deeplink(),
                purchase.expiresAt(),
                paymentId,
                storeId,
                plan,
                plan.label(),
                price.getPeriodDays());
    }

    public StoreSubscriptionView upgrade(CurrentUser caller, UUID storeId, SubscriptionPlan plan) {
        StoreSummary store = requireOwnedStore(caller, storeId);
        if (plan != SubscriptionPlan.STARTER) {
            throw new PlatformException(
                    ErrorCode.PAYMENT_REQUIRED,
                    "Paid subscription plans require checkout before activation");
        }
        transaction.executeWithoutResult(tx -> {
            Instant now = clock.instant();
            StoreSubscription sub = storeSubscriptions.findByStoreIdForUpdate(storeId).orElseGet(() -> {
                StoreSubscription created = new StoreSubscription();
                created.setStoreId(storeId);
                return created;
            });
            sub.setStoreName(store.name());
            sub.setPlan(SubscriptionPlan.STARTER);
            sub.setExpiresAt(null);
            sub.setUpdatedAt(now);
            storeSubscriptions.save(sub);
        });
        return getStoreSubscription(caller, storeId);
    }

    public StoreSubscriptionView getStoreSubscription(CurrentUser caller, UUID storeId) {
        StoreSummary store = requireOwnedStore(caller, storeId);
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            Instant now = clock.instant();
            StoreSubscription sub = storeSubscriptions.findById(storeId).orElseGet(() -> {
                StoreSubscription starter = new StoreSubscription();
                starter.setStoreId(storeId);
                starter.setStoreName(store.name());
                starter.setPlan(SubscriptionPlan.STARTER);
                starter.setUpdatedAt(now);
                return starter;
            });
            Map<String, BigDecimal> prices = new java.util.LinkedHashMap<>();
            int periodDays = DEFAULT_PERIOD_DAYS;
            for (PlanPrice p : planPrices.findByActiveTrueOrderByAmountAsc()) {
                prices.put(p.getPlan().name(), p.getAmount());
                periodDays = p.getPeriodDays();
            }
            return new StoreSubscriptionView(
                    storeId,
                    sub.getStoreName() != null ? sub.getStoreName() : store.name(),
                    sub.getPlan(),
                    sub.effectivePlan(now),
                    sub.getExpiresAt(),
                    sub.isActive(now),
                    prices,
                    periodDays);
        }));
    }

    public SubscriptionPaymentStatusView getPaymentStatus(CurrentUser caller, UUID paymentId) {
        SubscriptionPayment payment = readTransaction.execute(tx -> subscriptionPayments.findById(paymentId)
                .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Subscription payment not found")));
        if (!caller.hasRole("ADMIN") && !caller.id().equals(payment.getUserId())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Subscription payment not found");
        }
        if (payment.getStatus() == SubscriptionPaymentStatus.PENDING) {
            CheckResult checked = paywayClient.checkTransaction(payment.getTranId());
            if (checked.outcome() == CheckOutcome.PAID) {
                paymentService.settleByTranId(payment.getTranId(), checked.rawResponseJson());
                SubscriptionPayment refreshed = readTransaction.execute(
                        tx -> subscriptionPayments.findById(paymentId).orElseThrow());
                return new SubscriptionPaymentStatusView(
                        refreshed.getStatus(), refreshed.getPlan(), refreshed.getPaidAt());
            }
            if (checked.outcome() == CheckOutcome.FAILED) {
                paymentService.markFailedByTranId(payment.getTranId(), "PayWay declined or cancelled");
                return new SubscriptionPaymentStatusView(SubscriptionPaymentStatus.FAILED, payment.getPlan(), null);
            }
        }
        return new SubscriptionPaymentStatusView(payment.getStatus(), payment.getPlan(), payment.getPaidAt());
    }

    public SubscriptionPaymentStatusView simulatePayment(CurrentUser caller, UUID paymentId) {
        SubscriptionPayment payment = readTransaction.execute(tx -> subscriptionPayments.findById(paymentId)
                .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Subscription payment not found")));
        if (!caller.hasRole("ADMIN") && !caller.id().equals(payment.getUserId())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Subscription payment not found");
        }
        paymentService.settleByTranId(payment.getTranId(), "{\"simulated\":true}");
        SubscriptionPayment refreshed = readTransaction.execute(
                tx -> subscriptionPayments.findById(paymentId).orElseThrow());
        return new SubscriptionPaymentStatusView(refreshed.getStatus(), refreshed.getPlan(), refreshed.getPaidAt());
    }

    public PageResponse<SubscriptionPayment> listStorePayments(
            CurrentUser caller, UUID storeId, int page, int limit) {
        requireOwnedStore(caller, storeId);
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            Page<SubscriptionPayment> result = subscriptionPayments.findByStoreIdOrderByCreatedAtDesc(
                    storeId, PageRequest.of(page - 1, limit));
            return new PageResponse<>(
                    result.getContent(), result.getNumber() + 1, result.getSize(), result.getTotalElements());
        }));
    }

    public PageResponse<SubscriptionPayment> listAdminPayments(
            CurrentUser caller, SubscriptionPaymentStatus status, int page, int limit) {
        if (!caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Admin role required");
        }
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            PageRequest pageable = PageRequest.of(page - 1, limit);
            Page<SubscriptionPayment> result = status == null
                    ? subscriptionPayments.findAllByOrderByCreatedAtDesc(pageable)
                    : subscriptionPayments.findByStatusOrderByCreatedAtDesc(status, pageable);
            return new PageResponse<>(
                    result.getContent(), result.getNumber() + 1, result.getSize(), result.getTotalElements());
        }));
    }

    private StoreSummary requireOwnedStore(CurrentUser caller, UUID storeId) {
        StoreSummary store = storeClient.getStore(storeId);
        if (!caller.hasRole("ADMIN") && !caller.id().equals(store.ownerId())) {
            throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
        }
        return store;
    }
}
