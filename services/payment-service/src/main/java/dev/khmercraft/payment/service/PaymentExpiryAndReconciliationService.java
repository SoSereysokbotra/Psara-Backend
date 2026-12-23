package dev.khmercraft.payment.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.Money;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.payment.domain.PaymentIntent;
import dev.khmercraft.payment.domain.PaymentIntentStatus;
import dev.khmercraft.payment.domain.PaywayTransaction;
import dev.khmercraft.payment.domain.SubscriptionPayment;
import dev.khmercraft.payment.domain.SubscriptionPaymentStatus;
import dev.khmercraft.payment.repo.PaymentIntentRepository;
import dev.khmercraft.payment.repo.PaywayTransactionRepository;
import dev.khmercraft.payment.repo.SubscriptionPaymentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expires unpaid payments past the QR lifetime (P6-T15) and reconciles daily settlements (P6-T16). PayWay is asked
 * before anything expires: the callback may be lost and the payer gone, and an expired order is cancelled.
 */
@Component
public class PaymentExpiryAndReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentExpiryAndReconciliationService.class);

    /** A payment made in the last seconds of the QR still has to reach PayWay's records. */
    private static final Duration GRACE = Duration.ofMinutes(2);
    private static final Duration QR_LIFETIME = Duration.ofMinutes(30);

    private final PaymentIntentRepository intents;
    private final PaywayTransactionRepository transactions;
    private final SubscriptionPaymentRepository subscriptionPayments;
    private final PaymentApplicationService payments;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final AtomicReference<BigDecimal> settlementDiff = new AtomicReference<>(BigDecimal.ZERO);

    public PaymentExpiryAndReconciliationService(
            PaymentIntentRepository intents,
            PaywayTransactionRepository transactions,
            SubscriptionPaymentRepository subscriptionPayments,
            PaymentApplicationService payments,
            Outbox outbox,
            Clock clock,
            MeterRegistry meterRegistry,
            PlatformTransactionManager transactionManager) {
        this.intents = intents;
        this.transactions = transactions;
        this.subscriptionPayments = subscriptionPayments;
        this.payments = payments;
        this.outbox = outbox;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        meterRegistry.gauge("payment_settlement_diff_amount", settlementDiff, ref -> ref.get().doubleValue());
    }

    public record ReconciliationReport(
            int matchedCount,
            int mismatchedCount,
            BigDecimal localTotal,
            BigDecimal providerTotal,
            BigDecimal diffAmount) {
    }

    @Scheduled(fixedDelayString = "${khmercraft.payment.expiry-interval-ms:60000}")
    public void scheduledExpire() {
        expireStaleIntents();
        expireStaleSubscriptionPayments();
    }

    public int expireStaleIntents() {
        Instant now = clock.instant();
        List<PaymentIntent> expired = intents.findByStatusAndExpiresAtBefore(
                PaymentIntentStatus.PENDING, now.minus(GRACE));
        int count = 0;
        for (PaymentIntent candidate : expired) {
            if (!isUnpaid(openTransactions(candidate))) {
                continue;
            }
            Boolean updated = transaction.execute(tx -> {
                PaymentIntent locked = intents.findByIdForUpdate(candidate.getId()).orElse(null);
                if (locked == null || locked.getStatus() != PaymentIntentStatus.PENDING) {
                    return false;
                }
                locked.setStatus(PaymentIntentStatus.EXPIRED);
                locked.setUpdatedAt(now);
                if (locked.getOrderId() != null) {
                    outbox.append(new OutboxMessage(
                            "payment",
                            locked.getId(),
                            "payment.failed.v1",
                            Map.of(
                                    "paymentId", locked.getId(),
                                    "orderId", locked.getOrderId(),
                                    "reason", "EXPIRED"),
                            "payment:" + locked.getId() + ":expired"));
                }
                return true;
            });
            if (Boolean.TRUE.equals(updated)) {
                count++;
                log.info("Expired unpaid payment intent {} for order {}", candidate.getId(), candidate.getOrderId());
            }
        }
        return count;
    }

    /** An abandoned subscription QR ends as {@code FAILED}; one that was paid without a callback grants its plan. */
    public int expireStaleSubscriptionPayments() {
        Instant cutoff = clock.instant().minus(QR_LIFETIME).minus(GRACE);
        int count = 0;
        for (SubscriptionPayment stale : subscriptionPayments.findByStatusAndCreatedAtBefore(
                SubscriptionPaymentStatus.PENDING, cutoff)) {
            if (isUnpaid(List.of(stale.getTranId()))) {
                payments.markFailedByTranId(stale.getTranId(), "EXPIRED");
                count++;
            }
        }
        return count;
    }

    private List<String> openTransactions(PaymentIntent intent) {
        List<PaywayTransaction> open = List.of();
        if (intent.getOrderId() != null) {
            open = transactions.findByOrderIdAndStatus(intent.getOrderId(), "PENDING");
        } else if (intent.getPromotionSlideId() != null) {
            open = transactions.findByPromotionSlideIdAndStatus(intent.getPromotionSlideId(), "PENDING");
        }
        return open.stream().map(PaywayTransaction::getTranId).toList();
    }

    /** False when one was paid, and when PayWay cannot be asked: the payment then waits for the next run. */
    private boolean isUnpaid(List<String> tranIds) {
        for (String tranId : tranIds) {
            try {
                if (!payments.isUnpaidAtPayway(tranId)) {
                    log.info("Payment {} was paid without a callback; settled instead of expired", tranId);
                    return false;
                }
            } catch (PlatformException unavailable) {
                log.warn("Payment {} does not expire until PayWay can be asked: {}", tranId, unavailable.errorCode());
                return false;
            }
        }
        return true;
    }

    public ReconciliationReport reconcile(
            Instant from, Instant to, Map<String, BigDecimal> providerAmountsByTranId) {
        List<PaywayTransaction> settled = transactions.findByStatusAndPaidAtBetween("PAID", from, to);
        Money localTotal = new Money(BigDecimal.ZERO);
        Money providerTotal = new Money(BigDecimal.ZERO);
        int matched = 0;
        int mismatched = 0;

        for (PaywayTransaction tx : settled) {
            Money local = new Money(tx.getAmount());
            localTotal = localTotal.add(local);
            BigDecimal providerAmt = providerAmountsByTranId.get(tx.getTranId());
            if (providerAmt != null) {
                Money provider = new Money(providerAmt);
                providerTotal = providerTotal.add(provider);
                if (local.compareTo(provider) == 0) {
                    matched++;
                } else {
                    mismatched++;
                }
            } else {
                mismatched++;
            }
        }

        for (Map.Entry<String, BigDecimal> entry : providerAmountsByTranId.entrySet()) {
            boolean inLocal = settled.stream().anyMatch(t -> t.getTranId().equals(entry.getKey()));
            if (!inLocal) {
                providerTotal = providerTotal.add(new Money(entry.getValue()));
                mismatched++;
            }
        }

        BigDecimal diff = localTotal.subtract(providerTotal).amount().abs();
        settlementDiff.set(diff);
        return new ReconciliationReport(matched, mismatched, localTotal.amount(), providerTotal.amount(), diff);
    }
}
