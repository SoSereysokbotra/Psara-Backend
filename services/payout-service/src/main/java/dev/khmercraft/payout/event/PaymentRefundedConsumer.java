package dev.khmercraft.payout.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.payout.service.LedgerService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Applies {@code payment.refunded.v1} to the ledger (P9-T5); {@code amount} is that refund, not a total. */
@Component
public class PaymentRefundedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "payout.payment-refunded";
    public static final String PAYMENT_REFUNDED = "payment.refunded.v1";

    private final LedgerService ledger;

    public PaymentRefundedConsumer(
            ProcessedEvents processedEvents, PlatformTransactionManager transactionManager, LedgerService ledger) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.ledger = ledger;
    }

    record Payload(UUID paymentId, UUID orderId, BigDecimal amount, Instant refundedAt) {
    }

    @RabbitListener(queues = CONSUMER_GROUP)
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return PAYMENT_REFUNDED.equals(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        Payload payload = event.dataAs(Payload.class);
        if (payload.orderId() == null) {
            throw new IllegalArgumentException(PAYMENT_REFUNDED + " requires orderId");
        }
        ledger.recordRefund(event.id(), payload.orderId(), payload.amount(), payload.refundedAt());
    }
}
