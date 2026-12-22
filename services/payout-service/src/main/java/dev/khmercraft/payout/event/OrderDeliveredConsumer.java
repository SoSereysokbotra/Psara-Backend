package dev.khmercraft.payout.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.payout.service.LedgerService;
import java.time.Instant;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Accrues the payable ledger from {@code order.delivered.v1} (P9-T4). The settlement facts are read
 * from order-service; if it is unavailable the handler throws, the platform retries, and the event
 * is dead-lettered after the last attempt rather than accrued from a guess.
 */
@Component
public class OrderDeliveredConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "payout.order-delivered";
    public static final String ORDER_DELIVERED = "order.delivered.v1";

    private final LedgerService ledger;

    public OrderDeliveredConsumer(
            ProcessedEvents processedEvents, PlatformTransactionManager transactionManager, LedgerService ledger) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.ledger = ledger;
    }

    record Payload(UUID orderId, Instant occurredAt) {
    }

    @RabbitListener(queues = CONSUMER_GROUP)
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return ORDER_DELIVERED.equals(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        Payload payload = event.dataAs(Payload.class);
        if (payload.orderId() == null) {
            throw new IllegalArgumentException(ORDER_DELIVERED + " requires orderId");
        }
        ledger.accrue(payload.orderId(), payload.occurredAt(), event.time());
    }
}
