package dev.khmercraft.order.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.order.service.OrderLifecycleService;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Idempotently consumes payment.succeeded.v1, payment.failed.v1, and payment.refunded.v1 (P5-T13). */
@Component
public class PaymentEventConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "order.payment-events";
    public static final String PAYMENT_SUCCEEDED = "payment.succeeded.v1";
    public static final String PAYMENT_FAILED = "payment.failed.v1";
    public static final String PAYMENT_REFUNDED = "payment.refunded.v1";

    private static final Set<String> SUPPORTED = Set.of(PAYMENT_SUCCEEDED, PAYMENT_FAILED, PAYMENT_REFUNDED);
    private static final Logger log = LoggerFactory.getLogger(PaymentEventConsumer.class);

    private final OrderLifecycleService lifecycle;

    public PaymentEventConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            OrderLifecycleService lifecycle) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.lifecycle = lifecycle;
    }

    record Payload(UUID orderId, UUID slideId, String tranId, BigDecimal amount, String reason) {
    }

    @RabbitListener(queues = CONSUMER_GROUP)
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return SUPPORTED.contains(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        Payload payload = event.dataAs(Payload.class);
        if (payload.orderId() == null && payload.slideId() != null) {
            // A homepage slide payment (P10-T9): promotion-service's event, nothing for an order.
            log.debug("Ignoring {} {} for slide {}", event.type(), event.id(), payload.slideId());
            return;
        }
        if (payload.orderId() == null) {
            throw new IllegalArgumentException(event.type() + " requires orderId");
        }
        switch (event.type()) {
            case PAYMENT_SUCCEEDED -> lifecycle.markPaid(payload.orderId(), payload.tranId());
            case PAYMENT_FAILED -> lifecycle.onPaymentFailed(payload.orderId(), payload.reason());
            case PAYMENT_REFUNDED -> lifecycle.markRefunded(payload.orderId(), payload.amount());
            default -> log.warn("Unhandled payment event type {}", event.type());
        }
    }
}
