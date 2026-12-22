package dev.khmercraft.notification.config;

import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.notification.consumer.EmailRequestedConsumer;
import dev.khmercraft.notification.domain.NotificationRules;
import org.springframework.amqp.core.Declarables;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the {@code notification.email-requested} queue (the {@code <service>.<purpose>} naming
 * in EVENT_AND_SAGA_DESIGN §3) bound to the {@code kc.events} exchange on
 * {@code email.requested.v1}, with its DLQ on {@code kc.dlx}. The queue name is also the consumer
 * group, so the {@code processed_events} claim and the broker queue stay in lock-step.
 */
@Configuration
public class QueueConfiguration {

    @Bean
    Declarables emailRequestedQueue(@Value("${khmercraft.notification.email-queue:notification.email-requested}") String queue) {
        return EventTopology.consumerQueue(queue, EmailRequestedConsumer.EVENT_TYPE);
    }

    /** P12: every event that notifies someone (NotificationRules.HANDLED), on one queue and consumer group. */
    @Bean
    Declarables domainEventsQueue(@Value("${khmercraft.notification.events-queue:notification.domain-events}") String queue) {
        return EventTopology.consumerQueue(queue, NotificationRules.HANDLED.stream().sorted().toArray(String[]::new));
    }
}
