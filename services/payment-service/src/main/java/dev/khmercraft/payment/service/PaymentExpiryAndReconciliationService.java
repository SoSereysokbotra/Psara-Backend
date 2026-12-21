package dev.khmercraft.payment.service;

import dev.khmercraft.common.domain.Money;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.payment.domain.PaymentIntent;
import dev.khmercraft.payment.domain.PaymentIntentStatus;
import dev.khmercraft.payment.domain.PaywayTransaction;
import dev.khmercraft.payment.repo.PaymentIntentRepository;
import dev.khmercraft.payment.repo.PaywayTransactionRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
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
 * Expires unpaid payment intents past QR lifetime (P6-T15) and reconciles daily settlements (P6-T16).
 */
@Component
public class PaymentExpiryAndReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentExpiryAndReconciliationService.class);

    private final PaymentIntentRepository intents;
    private final PaywayTransactionRepository transactions;
    private final Outbox outbox;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final AtomicReference<BigDecimal> settlementDiff = new AtomicReference<>(BigDecimal.ZERO);

    public PaymentExpiryAndReconciliationService(
            PaymentIntentRepository intents,
            PaywayTransactionRepository transactions,
            Outbox outbox,
            Clock clock,
            MeterRegistry meterRegistry,
            PlatformTransactionManager transactionManager) {
        this.intents = intents;
        this.transactions = transactions;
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
    }

    public int expireStaleIntents() {
        Instant now = clock.instant();
        List<PaymentIntent> expired = intents.findByStatusAndExpiresAtBefore(PaymentIntentStatus.PENDING, now);
        int count = 0;
        for (PaymentIntent candidate : expired) {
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
