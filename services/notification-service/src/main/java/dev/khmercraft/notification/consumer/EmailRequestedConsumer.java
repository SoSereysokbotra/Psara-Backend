package dev.khmercraft.notification.consumer;

import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.notification.service.EmailDeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Consumes {@code email.requested.v1} (spec §19.8, Appendix A): render the template, send the mail,
 * log it — exactly once per {@code (eventId, templateCode)} (SERVICE_CATALOG §3.14), with the
 * claim, send and log row in the consumer transaction provided by {@link IdempotentEventConsumer}.
 * Unknown event types are skipped and logged by the base class; a structurally wrong payload is a
 * poison message that retries then dead-letters. Variables (codes, reset tokens) are never logged.
 */
@Component
public class EmailRequestedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "notification.email-requested";
    public static final String EVENT_TYPE = "email.requested.v1";

    private static final Logger log = LoggerFactory.getLogger(EmailRequestedConsumer.class);

    private final EmailDeliveryService deliveryService;

    public EmailRequestedConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            EmailDeliveryService deliveryService) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.deliveryService = deliveryService;
    }

    @RabbitListener(queues = "${khmercraft.notification.email-queue:notification.email-requested}")
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return EVENT_TYPE.equals(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        EmailRequested requested = event.dataAs(EmailRequested.class);
        requireText(requested.template(), "template");
        requireText(requested.to(), "to");
        if (requested.variables() == null) {
            throw new IllegalArgumentException("email.requested.v1 requires variables");
        }
        log.debug("email requested eventId={} template={} locale={}", event.id(), requested.template(), requested.localeOrDefault());
        deliveryService.deliver(
                requested.templateCode(), requested.to(), requested.localeOrDefault(), requested.variablesOrEmpty());
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("email.requested.v1 requires " + field);
        }
    }
}
