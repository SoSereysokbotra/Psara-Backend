package dev.khmercraft.payment.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.payment.service.PaymentApplicationService;
import java.util.Set;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Consumes order.placed.v1 and order.cancelled.v1 idempotently (P6 §2.5). */
@Component
public class OrderEventConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "payment.order-events";
    public static final String ORDER_PLACED = "order.placed.v1";
    public static final String ORDER_CANCELLED = "order.cancelled.v1";

    private static final Set<String> SUPPORTED = Set.of(ORDER_PLACED, ORDER_CANCELLED);

    private final PaymentApplicationService paymentService;

    public OrderEventConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            PaymentApplicationService paymentService) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.paymentService = paymentService;
    }

    record Payload(UUID orderId) {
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
        if (payload.orderId() == null) {
            throw new IllegalArgumentException(event.type() + " requires orderId");
        }
        if (ORDER_CANCELLED.equals(event.type())) {
            paymentService.markOrderCancelled(payload.orderId());
        }
    }
}
