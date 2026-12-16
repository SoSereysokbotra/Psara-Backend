package dev.khmercraft.catalog.config;

import dev.khmercraft.catalog.event.ReviewAggregateUpdatedConsumer;
import dev.khmercraft.messaging.EventTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The review aggregate queue, bound to {@code kc.events} with its DLQ; off until P8 publishes the event. */
@Configuration
@ConditionalOnProperty(name = "khmercraft.catalog.review-aggregates.enabled", havingValue = "true")
public class QueueConfiguration {

    @Bean
    Declarables reviewAggregateUpdatedQueue() {
        return EventTopology.consumerQueue(
                ReviewAggregateUpdatedConsumer.CONSUMER_GROUP, ReviewAggregateUpdatedConsumer.EVENT_TYPE);
    }
}
