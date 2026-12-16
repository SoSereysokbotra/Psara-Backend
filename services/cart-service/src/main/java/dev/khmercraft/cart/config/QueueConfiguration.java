package dev.khmercraft.cart.config;

import dev.khmercraft.cart.event.ProductUpdatedConsumer;
import dev.khmercraft.messaging.EventTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The cart consumer is off until catalog-service publishes product.updated.v1 in P7. */
@Configuration
@ConditionalOnProperty(name = "khmercraft.cart.product-updates.enabled", havingValue = "true")
public class QueueConfiguration {

    @Bean
    Declarables productUpdatedQueue() {
        return EventTopology.consumerQueue(ProductUpdatedConsumer.CONSUMER_GROUP, ProductUpdatedConsumer.EVENT_TYPE);
    }
}
