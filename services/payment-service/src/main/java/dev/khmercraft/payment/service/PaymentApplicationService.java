package dev.khmercraft.payment.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.Money;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.payment.config.PaywayProperties;
import dev.khmercraft.payment.domain.PaymentAttempt;
import dev.khmercraft.payment.domain.PaymentIntent;
import dev.khmercraft.payment.domain.PaymentIntentStatus;
import dev.khmercraft.payment.domain.PaywayTransaction;
import dev.khmercraft.payment.domain.Refund;
import dev.khmercraft.payment.domain.RefundStatus;
import dev.khmercraft.payment.domain.StoreSubscription;
import dev.khmercraft.payment.domain.SubscriptionPayment;
import dev.khmercraft.payment.domain.SubscriptionPaymentStatus;
import dev.khmercraft.payment.payway.PaywayClient;
import dev.khmercraft.payment.payway.PaywayClient.CheckOutcome;
import dev.khmercraft.payment.payway.PaywayClient.CheckResult;
import dev.khmercraft.payment.payway.PaywayClient.ItemLine;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseRequest;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseResult;
import dev.khmercraft.payment.payway.PaywaySigner;
import dev.khmercraft.payment.payway.PaywayTranIdGenerator;
import dev.khmercraft.payment.repo.PaymentAttemptRepository;
import dev.khmercraft.payment.repo.PaymentIntentRepository;
import dev.khmercraft.payment.repo.PaywayTransactionRepository;
import dev.khmercraft.payment.repo.PlanPriceRepository;
import dev.khmercraft.payment.repo.RefundRepository;
import dev.khmercraft.payment.repo.StoreSubscriptionRepository;
import dev.khmercraft.payment.repo.SubscriptionPaymentRepository;
import dev.khmercraft.payment.service.OrderPaymentClient.OrderSummary;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Domain orchestration for order payments, PayWay KHQR checkout, idempotent settlement, and refunds.
 */
@Service
public class PaymentApplicationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentApplicationService.class);
    private static final int DEFAULT_PERIOD_DAYS = 30;

    private final PaymentIntentRepository intents;
    private final PaymentAttemptRepository attempts;
    private final PaywayTransactionRepository transactions;
    private final RefundRepository refunds;
    private final SubscriptionPaymentRepository subscriptionPayments;
    private final StoreSubscriptionRepository storeSubscriptions;
    private final PlanPriceRepository planPrices;
    private final OrderPaymentClient orderClient;
    private final PaywayClient paywayClient;
    private final PaywayTranIdGenerator tranIdGenerator;
    private final PaywayProperties paywayProperties;
    private final IdGenerator ids;
    private final Clock clock;
    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;

    public PaymentApplicationService(
            PaymentIntentRepository intents,
            PaymentAttemptRepository attempts,
            PaywayTransactionRepository transactions,
            RefundRepository refunds,
            SubscriptionPaymentRepository subscriptionPayments,
            StoreSubscriptionRepository storeSubscriptions,
            PlanPriceRepository planPrices,
            OrderPaymentClient orderClient,
            PaywayClient paywayClient,
            PaywayTranIdGenerator tranIdGenerator,
            PaywayProperties paywayProperties,
            IdGenerator ids,
            Clock clock,
            Outbox outbox,
            PlatformTransactionManager transactionManager) {
        this.intents = intents;
        this.attempts = attempts;
        this.transactions = transactions;
        this.refunds = refunds;
        this.subscriptionPayments = subscriptionPayments;
        this.storeSubscriptions = storeSubscriptions;
        this.planPrices = planPrices;
        this.orderClient = orderClient;
        this.paywayClient = paywayClient;
        this.tranIdGenerator = tranIdGenerator;
        this.paywayProperties = paywayProperties;
        this.ids = ids;
        this.clock = clock;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public record CheckoutQrResult(
            String tranId,
            String orderNumber,
            BigDecimal amount,
            String currency,
            String qrImage,
            String qrString,
            String deeplink,
            String appStore,
            String playStore,
            Instant expiresAt) {
    }

    /**
     * A PayWay QR for a homepage slide (P10-T9). No {@code qrImage}: PayWay returns it as base64,
     * which no response may carry (A-15); the client renders {@code qrString}.
     */
    public record SlidePaymentResult(
            UUID paymentId,
            String tranId,
            BigDecimal amount,
            String currency,
            String qrString,
            String deeplink,
            String appStore,
            String playStore,
            Instant expiresAt) {
    }

    public record OrderPaymentStatusResult(
            String orderNumber,
            String paymentStatus,
            String orderStatus,
            boolean paid) {
    }

    public CheckoutQrResult createInternalOrderPayment(
            UUID orderId, String orderNumber, UUID buyerId, BigDecimal amount) {
        BigDecimal normalizedAmount = new Money(amount).amount();
        return executePurchaseForOrder(
                orderId,
                orderNumber,
                buyerId,
                normalizedAmount,
                List.of(new ItemLine("Order " + orderNumber, 1, normalizedAmount)),
                null,
                null);
    }

    /**
     * Starts a PayWay payment for a promotion slide (BR-47, Q-09). One intent per slide; each call
     * opens a new PayWay attempt on it. A slide whose intent is already paid is {@code 400 ALREADY_PAID}.
     */
    public SlidePaymentResult createSlidePayment(UUID slideId, UUID sellerUserId, BigDecimal amount, String title) {
        BigDecimal normalizedAmount = new Money(amount).amount();
        boolean alreadyPaid = Boolean.TRUE.equals(readTransaction.execute(tx -> intents.findByPromotionSlideId(slideId)
                .map(intent -> intent.getStatus() == PaymentIntentStatus.PAID)
                .orElse(false)));
        if (alreadyPaid) {
            throw new PlatformException(ErrorCode.ALREADY_PAID, "This slide is already paid");
        }
        String tranId = tranIdGenerator.nextTranId();
        String label = title == null || title.isBlank() ? "Homepage slide" : "Homepage slide: " + title.trim();
        PurchaseResult purchase = paywayClient.purchase(new PurchaseRequest(
                tranId, normalizedAmount, List.of(new ItemLine(label, 1, normalizedAmount)), "Psara", "Seller", null, null));

        UUID paymentId = Objects.requireNonNull(transaction.execute(tx -> {
            Instant now = clock.instant();
            PaymentIntent intent = intents.findByPromotionSlideIdForUpdate(slideId).orElseGet(() -> {
                PaymentIntent created = new PaymentIntent();
                created.setId(ids.nextId());
                created.setPromotionSlideId(slideId);
                created.setBuyerId(sellerUserId);
                created.setIdempotencyKey("slide:" + slideId);
                created.setCurrency("USD");
                created.setMethod("ABA_PAYWAY");
                created.setStatus(PaymentIntentStatus.PENDING);
                created.setCreatedAt(now);
                return created;
            });
            if (intent.getStatus() == PaymentIntentStatus.PAID) {
                throw new PlatformException(ErrorCode.ALREADY_PAID, "This slide is already paid");
            }
            intent.setAmount(normalizedAmount);
            intent.setStatus(PaymentIntentStatus.PENDING);
            intent.setExpiresAt(purchase.expiresAt());
            intent.setUpdatedAt(now);
            intents.save(intent);

            PaymentAttempt attempt = new PaymentAttempt();
            attempt.setId(ids.nextId());
            attempt.setIntentId(intent.getId());
            attempt.setTranId(tranId);
            attempt.setProvider("ABA_PAYWAY");
            attempt.setResponsePayload(purchase.rawResponseJson());
            attempt.setStatus("PENDING");
            attempt.setCreatedAt(now);
            attempts.save(attempt);

            PaywayTransaction paywayTx = new PaywayTransaction();
            paywayTx.setId(ids.nextId());
            paywayTx.setTranId(tranId);
            paywayTx.setPromotionSlideId(slideId);
            paywayTx.setAmount(normalizedAmount);
            paywayTx.setCurrency("USD");
            paywayTx.setStatus("PENDING");
            paywayTx.setCreatedAt(now);
            transactions.save(paywayTx);
            return intent.getId();
        }));

        return new SlidePaymentResult(
                paymentId,
                tranId,
                normalizedAmount,
                "USD",
                purchase.qrString(),
                purchase.deeplink(),
                purchase.appStore(),
                purchase.playStore(),
                purchase.expiresAt());
    }

    public CheckoutQrResult checkoutOrder(CurrentUser caller, UUID orderId) {
        OrderSummary order = orderClient.getOrder(orderId);
        if (!caller.id().equals(order.buyerId()) && !caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        }
        if ("PAID".equals(order.paymentStatus())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_PAYABLE, "Order is already paid");
        }
        if ("CANCELLED".equals(order.orderStatus()) || "REFUNDED".equals(order.paymentStatus())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_PAYABLE, "Order is not payable");
        }

        BigDecimal amount = new Money(order.totalAmount()).amount();
        List<ItemLine> items = (order.items() == null || order.items().isEmpty())
                ? List.of(new ItemLine("Order " + order.orderNumber(), 1, amount))
                : order.items().stream()
                        .map(i -> new ItemLine(i.productName(), i.quantity(), new Money(i.price()).amount()))
                        .toList();

        return executePurchaseForOrder(
                order.id(),
                order.orderNumber(),
                order.buyerId(),
                amount,
                items,
                order.buyerName(),
                order.buyerPhone());
    }

    public OrderPaymentStatusResult getOrderPaymentStatus(CurrentUser caller, UUID orderId) {
        OrderSummary order = orderClient.getOrder(orderId);
        if (!caller.id().equals(order.buyerId()) && !caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        }
        if ("PAID".equals(order.paymentStatus())) {
            return new OrderPaymentStatusResult(order.orderNumber(), "PAID", order.orderStatus(), true);
        }

        Optional<PaymentIntent> intentOpt = readTransaction.execute(tx -> intents.findByOrderId(orderId));
        if (intentOpt.isPresent()) {
            PaymentIntent intent = intentOpt.get();
            if (intent.getStatus() == PaymentIntentStatus.PAID) {
                return new OrderPaymentStatusResult(order.orderNumber(), "PAID", order.orderStatus(), true);
            }
            Optional<PaywayTransaction> txOpt = readTransaction.execute(tx ->
                    transactions.findByTranId(latestTranIdForIntent(orderId).orElse("")));
            if (txOpt.isPresent() && "PENDING".equals(txOpt.get().getStatus())) {
                CheckResult checked = paywayClient.checkTransaction(txOpt.get().getTranId());
                if (checked.outcome() == CheckOutcome.PAID) {
                    settleByTranId(txOpt.get().getTranId(), checked.rawResponseJson());
                    return new OrderPaymentStatusResult(order.orderNumber(), "PAID", order.orderStatus(), true);
                }
                if (checked.outcome() == CheckOutcome.FAILED) {
                    markFailedByTranId(txOpt.get().getTranId(), "PayWay declined or cancelled");
                    return new OrderPaymentStatusResult(order.orderNumber(), "FAILED", order.orderStatus(), false);
                }
            }
        }
        return new OrderPaymentStatusResult(
                order.orderNumber(), order.paymentStatus(), order.orderStatus(), false);
    }

    /**
     * A callback only triggers a lookup; PayWay's answer settles. When the lookup fails the callback is still
     * accepted (§20.5): the payer's polling or the expiry job asks again.
     */
    public void handleCallback(Map<String, Object> body, String signature, String rawCallbackJson) {
        String tranId = textOrNull(body.get("tran_id"));
        requireValidSignature(body, signature, tranId);
        if (tranId == null || tranId.isBlank()) {
            log.info("Ignoring PayWay callback with missing tran_id");
            return;
        }
        Optional<PaywayTransaction> existing = readTransaction.execute(tx -> transactions.findByTranId(tranId.trim()));
        if (existing.isEmpty()) {
            log.info("Ignoring PayWay callback for unknown tran_id {}", tranId);
            return;
        }
        if ("PAID".equals(existing.get().getStatus())) {
            return;
        }
        CheckResult checked;
        try {
            checked = paywayClient.checkTransaction(tranId.trim());
        } catch (PlatformException unavailable) {
            log.warn("PayWay callback for tran_id {} could not be checked yet: {}", tranId, unavailable.errorCode());
            return;
        }
        if (checked.outcome() == CheckOutcome.PAID) {
            settleByTranId(tranId.trim(), rawCallbackJson != null ? rawCallbackJson : checked.rawResponseJson());
        } else if (checked.outcome() == CheckOutcome.FAILED) {
            markFailedByTranId(tranId.trim(), "PayWay declined or cancelled");
        }
    }

    /** ABA signs in a header; {@code hash} in the body, over {@code tran_id} and {@code status}, is the older form. */
    private void requireValidSignature(Map<String, Object> body, String signature, String tranId) {
        String key = paywayProperties.apiKey();
        String hash = textOrNull(body.get("hash"));
        boolean valid = true;
        if (signature != null && !signature.isBlank()) {
            valid = PaywaySigner.verifyHmac(PaywaySigner.callbackPayload(body), signature, key);
        } else if (hash != null && !hash.isBlank()) {
            String status = textOrNull(body.get("status"));
            valid = PaywaySigner.verifyHmac((tranId != null ? tranId : "") + (status != null ? status : ""), hash, key);
        }
        if (!valid) {
            throw new PlatformException(ErrorCode.SIGNATURE_INVALID, "Invalid PayWay callback signature");
        }
    }

    private static String textOrNull(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * Asks PayWay about a payment nobody waits for any more, and settles it when it was paid after all.
     *
     * @return whether PayWay says it is not paid; throws when PayWay cannot be asked
     */
    public boolean isUnpaidAtPayway(String tranId) {
        CheckResult checked = paywayClient.checkTransaction(tranId);
        if (checked.outcome() == CheckOutcome.PAID) {
            settleByTranId(tranId, checked.rawResponseJson());
            return false;
        }
        return true;
    }

    public void settleByTranId(String tranId, String rawJson) {
        UUID orderToNotify = transaction.execute(tx -> {
            PaywayTransaction paywayTx = transactions.findByTranIdForUpdate(tranId).orElse(null);
            if (paywayTx == null || "PAID".equals(paywayTx.getStatus())) {
                return null;
            }
            Instant now = clock.instant();
            paywayTx.setStatus("PAID");
            paywayTx.setPaidAt(now);
            if (rawJson != null) {
                paywayTx.setRawCallback(rawJson);
            }

            attempts.findByTranId(tranId).ifPresent(attempt -> attempt.setStatus("PAID"));

            if (paywayTx.getOrderId() != null) {
                PaymentIntent intent = intents.findByOrderIdForUpdate(paywayTx.getOrderId()).orElse(null);
                if (intent != null && intent.getStatus() != PaymentIntentStatus.PAID) {
                    intent.setStatus(PaymentIntentStatus.PAID);
                    intent.setUpdatedAt(now);
                    Map<String, Object> event = new LinkedHashMap<>();
                    event.put("paymentId", intent.getId());
                    event.put("orderId", intent.getOrderId());
                    event.put("tranId", tranId);
                    event.put("provider", "ABA_PAYWAY");
                    event.put("amount", intent.getAmount());
                    event.put("currency", intent.getCurrency());
                    event.put("paidAt", now);
                    outbox.append(new OutboxMessage(
                            "payment",
                            intent.getId(),
                            "payment.succeeded.v1",
                            event,
                            "payment:" + intent.getId() + ":succeeded"));
                    return intent.getOrderId();
                }
            } else if (paywayTx.getSubscriptionPaymentId() != null) {
                settleSubscriptionInTransaction(paywayTx.getSubscriptionPaymentId(), now);
            } else if (paywayTx.getPromotionSlideId() != null) {
                settleSlideInTransaction(paywayTx.getPromotionSlideId(), tranId, now);
            }
            return null;
        });

        if (orderToNotify != null) {
            orderClient.markPaidBestEffort(orderToNotify, tranId);
        }
    }

    public void markFailedByTranId(String tranId, String reason) {
        transaction.executeWithoutResult(tx -> {
            PaywayTransaction paywayTx = transactions.findByTranIdForUpdate(tranId).orElse(null);
            if (paywayTx == null || "PAID".equals(paywayTx.getStatus()) || "FAILED".equals(paywayTx.getStatus())) {
                return;
            }
            Instant now = clock.instant();
            paywayTx.setStatus("FAILED");
            attempts.findByTranId(tranId).ifPresent(attempt -> attempt.setStatus("FAILED"));
            if (paywayTx.getOrderId() != null) {
                intents.findByOrderIdForUpdate(paywayTx.getOrderId()).ifPresent(intent -> {
                    if (intent.getStatus() == PaymentIntentStatus.PENDING) {
                        intent.setStatus(PaymentIntentStatus.FAILED);
                        intent.setUpdatedAt(now);
                        outbox.append(new OutboxMessage(
                                "payment",
                                intent.getId(),
                                "payment.failed.v1",
                                Map.of(
                                        "paymentId", intent.getId(),
                                        "orderId", intent.getOrderId(),
                                        "reason", reason),
                                "payment:" + intent.getId() + ":failed"));
                    }
                });
            } else if (paywayTx.getPromotionSlideId() != null) {
                intents.findByPromotionSlideIdForUpdate(paywayTx.getPromotionSlideId()).ifPresent(intent -> {
                    if (intent.getStatus() == PaymentIntentStatus.PENDING) {
                        intent.setStatus(PaymentIntentStatus.FAILED);
                        intent.setUpdatedAt(now);
                    }
                });
            } else if (paywayTx.getSubscriptionPaymentId() != null) {
                subscriptionPayments.findByIdForUpdate(paywayTx.getSubscriptionPaymentId()).ifPresent(sub -> {
                    if (sub.getStatus() == SubscriptionPaymentStatus.PENDING) {
                        sub.setStatus(SubscriptionPaymentStatus.FAILED);
                        sub.setUpdatedAt(now);
                    }
                });
            }
        });
    }

    /**
     * Marks a slide's intent paid and publishes {@code payment.succeeded.v1} with {@code slideId} and
     * no {@code orderId}; promotion-service sets {@code isPaid} from it (BR-47).
     */
    private void settleSlideInTransaction(UUID slideId, String tranId, Instant now) {
        PaymentIntent intent = intents.findByPromotionSlideIdForUpdate(slideId).orElse(null);
        if (intent == null || intent.getStatus() == PaymentIntentStatus.PAID) {
            return;
        }
        intent.setStatus(PaymentIntentStatus.PAID);
        intent.setUpdatedAt(now);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("paymentId", intent.getId());
        event.put("slideId", slideId);
        event.put("tranId", tranId);
        event.put("provider", "ABA_PAYWAY");
        event.put("amount", intent.getAmount());
        event.put("currency", intent.getCurrency());
        event.put("paidAt", now);
        outbox.append(new OutboxMessage(
                "payment",
                intent.getId(),
                "payment.succeeded.v1",
                event,
                "payment:" + intent.getId() + ":succeeded"));
    }

    void settleSubscriptionInTransaction(UUID subscriptionPaymentId, Instant now) {
        SubscriptionPayment subPayment = subscriptionPayments.findByIdForUpdate(subscriptionPaymentId).orElse(null);
        if (subPayment == null || subPayment.getStatus() == SubscriptionPaymentStatus.PAID) {
            return;
        }
        int periodDays = planPrices.findById(subPayment.getPlan())
                .map(p -> p.getPeriodDays())
                .orElse(DEFAULT_PERIOD_DAYS);

        StoreSubscription sub = storeSubscriptions.findByStoreIdForUpdate(subPayment.getStoreId())
                .orElseGet(() -> {
                    StoreSubscription created = new StoreSubscription();
                    created.setStoreId(subPayment.getStoreId());
                    created.setUpdatedAt(now);
                    return created;
                });

        // BR-33: extend from max(now, currentExpiry).
        Instant base = (sub.getExpiresAt() != null && sub.getExpiresAt().isAfter(now)) ? sub.getExpiresAt() : now;
        Instant periodEnd = base.plus(Duration.ofDays(periodDays));

        sub.setPlan(subPayment.getPlan());
        sub.setExpiresAt(periodEnd);
        sub.setUpdatedAt(now);
        storeSubscriptions.save(sub);

        subPayment.setStatus(SubscriptionPaymentStatus.PAID);
        subPayment.setPeriodStart(base);
        subPayment.setPeriodEnd(periodEnd);
        subPayment.setPaidAt(now);
        subPayment.setUpdatedAt(now);

        outbox.append(new OutboxMessage(
                "subscription",
                subPayment.getId(),
                "subscription.paid.v1",
                Map.of(
                        "paymentId", subPayment.getId(),
                        "storeId", subPayment.getStoreId(),
                        "plan", subPayment.getPlan().name(),
                        "periodStart", base,
                        "periodEnd", periodEnd,
                        "amount", subPayment.getAmount()),
                "subscription:" + subPayment.getId() + ":paid"));
    }

    public PaymentIntent getPayment(CurrentUser caller, UUID paymentId) {
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            PaymentIntent intent = intents.findById(paymentId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Payment not found"));
            if (!caller.hasRole("ADMIN") && !caller.id().equals(intent.getBuyerId())) {
                throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Payment not found");
            }
            return intent;
        }));
    }

    public Refund refundPayment(CurrentUser caller, UUID paymentId, BigDecimal requestedAmount, String reason) {
        if (!caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Admin role required");
        }
        return Objects.requireNonNull(transaction.execute(tx -> {
            PaymentIntent intent = intents.findByIdForUpdate(paymentId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Payment not found"));
            if (intent.getStatus() != PaymentIntentStatus.PAID && intent.getStatus() != PaymentIntentStatus.REFUNDED) {
                throw new PlatformException(ErrorCode.ORDER_NOT_PAYABLE, "Payment is not settled");
            }
            BigDecimal amount = requestedAmount != null
                    ? new Money(requestedAmount).amount()
                    : intent.getAmount();
            BigDecimal alreadyRefunded = refunds.sumRefundedAmount(paymentId, RefundStatus.FAILED);
            BigDecimal remaining = new Money(intent.getAmount()).subtract(new Money(alreadyRefunded)).amount();
            if (amount.signum() <= 0 || amount.compareTo(remaining) > 0) {
                throw new PlatformException(
                        ErrorCode.VALIDATION_ERROR,
                        "Refund amount exceeds remaining paid balance");
            }

            Instant now = clock.instant();
            Refund refund = new Refund();
            refund.setId(ids.nextId());
            refund.setPaymentId(paymentId);
            refund.setOrderId(intent.getOrderId());
            refund.setAmount(amount);
            refund.setReason(reason != null && !reason.isBlank() ? reason.trim() : "Admin refund");
            refund.setStatus(RefundStatus.COMPLETED);
            refund.setCreatedAt(now);
            refund.setCompletedAt(now);
            refunds.save(refund);

            BigDecimal newTotalRefunded = new Money(alreadyRefunded).add(new Money(amount)).amount();
            if (newTotalRefunded.compareTo(intent.getAmount()) >= 0) {
                intent.setStatus(PaymentIntentStatus.REFUNDED);
                intent.setUpdatedAt(now);
            }

            if (intent.getOrderId() != null) {
                outbox.append(new OutboxMessage(
                        "payment",
                        paymentId,
                        "payment.refunded.v1",
                        Map.of(
                                "paymentId", paymentId,
                                "orderId", intent.getOrderId(),
                                "amount", amount,
                                "refundedAt", now),
                        "payment:" + refund.getId() + ":refunded"));
            }
            return refund;
        }));
    }

    public void markOrderCancelled(UUID orderId) {
        transaction.executeWithoutResult(tx -> intents.findByOrderIdForUpdate(orderId).ifPresent(intent -> {
            if (intent.getStatus() == PaymentIntentStatus.PENDING) {
                intent.setStatus(PaymentIntentStatus.FAILED);
                intent.setUpdatedAt(clock.instant());
            }
        }));
    }

    private CheckoutQrResult executePurchaseForOrder(
            UUID orderId,
            String orderNumber,
            UUID buyerId,
            BigDecimal amount,
            List<ItemLine> items,
            String buyerName,
            String buyerPhone) {
        String tranId = tranIdGenerator.nextTranId();
        String[] names = splitName(buyerName);
        PurchaseResult purchase = paywayClient.purchase(new PurchaseRequest(
                tranId, amount, items, names[0], names[1], null, buyerPhone));

        transaction.executeWithoutResult(tx -> {
            Instant now = clock.instant();
            PaymentIntent intent = intents.findByOrderIdForUpdate(orderId).orElseGet(() -> {
                PaymentIntent created = new PaymentIntent();
                created.setId(ids.nextId());
                created.setOrderId(orderId);
                created.setBuyerId(buyerId);
                created.setIdempotencyKey("order:" + orderId);
                created.setAmount(amount);
                created.setCurrency("USD");
                created.setMethod("ABA_PAYWAY");
                created.setStatus(PaymentIntentStatus.PENDING);
                created.setCreatedAt(now);
                return created;
            });
            intent.setExpiresAt(purchase.expiresAt());
            intent.setUpdatedAt(now);
            intents.save(intent);

            PaymentAttempt attempt = new PaymentAttempt();
            attempt.setId(ids.nextId());
            attempt.setIntentId(intent.getId());
            attempt.setTranId(tranId);
            attempt.setProvider("ABA_PAYWAY");
            attempt.setResponsePayload(purchase.rawResponseJson());
            attempt.setStatus("PENDING");
            attempt.setCreatedAt(now);
            attempts.save(attempt);

            PaywayTransaction paywayTx = new PaywayTransaction();
            paywayTx.setId(ids.nextId());
            paywayTx.setTranId(tranId);
            paywayTx.setOrderId(orderId);
            paywayTx.setAmount(amount);
            paywayTx.setCurrency("USD");
            paywayTx.setStatus("PENDING");
            paywayTx.setCreatedAt(now);
            transactions.save(paywayTx);
        });

        return new CheckoutQrResult(
                tranId,
                orderNumber,
                amount,
                "USD",
                purchase.qrImage(),
                purchase.qrString(),
                purchase.deeplink(),
                purchase.appStore(),
                purchase.playStore(),
                purchase.expiresAt());
    }

    private Optional<String> latestTranIdForIntent(UUID orderId) {
        return transactions.findAll().stream()
                .filter(t -> orderId.equals(t.getOrderId()))
                .max(java.util.Comparator.comparing(PaywayTransaction::getCreatedAt))
                .map(PaywayTransaction::getTranId);
    }

    private static String[] splitName(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return new String[] {"Psara", "Buyer"};
        }
        String trimmed = fullName.trim();
        int space = trimmed.indexOf(' ');
        if (space < 0) {
            return new String[] {trimmed, ""};
        }
        return new String[] {trimmed.substring(0, space), trimmed.substring(space + 1).trim()};
    }
}
