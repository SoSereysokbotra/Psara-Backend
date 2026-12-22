package dev.khmercraft.notification.consumer;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.notification.domain.NotificationRules;
import dev.khmercraft.notification.service.NotificationIntake;
import java.util.Map;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The domain events that notify someone (P12-T3, Q-113), on queue {@code notification.domain-events}. The
 * {@code processed_events} claim makes a redelivered event a no-op (NOTIF-2); a malformed one retries and is
 * dead-lettered.
 */
@Component
public class DomainEventConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "notification.domain-events";

    private final NotificationIntake intake;

    public DomainEventConsumer(
            ProcessedEvents processedEvents, PlatformTransactionManager transactionManager, NotificationIntake intake) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.intake = intake;
    }

    @RabbitListener(queues = "${khmercraft.notification.events-queue:notification.domain-events}")
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return NotificationRules.HANDLED.contains(type);
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void handle(EventEnvelope event) {
        Map<String, Object> data = event.dataAs(Map.class);
        if (data == null) {
            throw new IllegalArgumentException(event.type() + " has no data");
        }
        intake.accept(event.id(), event.type(), data);
    }
}
