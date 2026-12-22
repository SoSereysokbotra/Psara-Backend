package dev.khmercraft.analytics.consumer;

import dev.khmercraft.analytics.service.AnalyticsIntake;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import java.util.Map;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** The analytics queue (P12-T7): each event is claimed once per id and applied in the same transaction (ANA-2). */
@Component
public class DomainEventConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "analytics.domain-events";

    private final AnalyticsIntake intake;

    public DomainEventConsumer(ProcessedEvents processedEvents, PlatformTransactionManager transactionManager,
            AnalyticsIntake intake) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.intake = intake;
    }

    @RabbitListener(queues = "${khmercraft.analytics.events-queue:analytics.domain-events}")
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return AnalyticsIntake.HANDLED.contains(type);
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void handle(EventEnvelope event) {
        Map<String, Object> data = event.dataAs(Map.class);
        if (data == null || event.time() == null) {
            throw new IllegalArgumentException(event.type() + " has no data or time");
        }
        intake.accept(event.type(), data, event.time());
    }
}
