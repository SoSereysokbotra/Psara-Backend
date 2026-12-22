package dev.khmercraft.catalog.config;

import dev.khmercraft.catalog.event.MediaReadyConsumer;
import dev.khmercraft.catalog.event.PosRefundCompletedConsumer;
import dev.khmercraft.catalog.event.StoreUpdatedConsumer;
import dev.khmercraft.messaging.EventTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Queues bound to {@code kc.events} for store-name sync, media readiness and POS refund restocking. */
@Configuration
public class CatalogWriteQueueConfiguration {

    @Bean
    Declarables storeUpdatedQueue() {
        return EventTopology.consumerQueue(
                StoreUpdatedConsumer.CONSUMER_GROUP, StoreUpdatedConsumer.EVENT_TYPE);
    }

    @Bean
    Declarables mediaReadyQueue() {
        return EventTopology.consumerQueue(
                MediaReadyConsumer.CONSUMER_GROUP, MediaReadyConsumer.EVENT_TYPE);
    }

    @Bean
    Declarables posRefundCompletedQueue() {
        return EventTopology.consumerQueue(
                PosRefundCompletedConsumer.CONSUMER_GROUP, PosRefundCompletedConsumer.EVENT_TYPE);
    }
}
