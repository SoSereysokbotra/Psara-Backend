package dev.khmercraft.payment.config;

import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.payment.event.OrderEventConsumer;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QueueConfiguration {

    @Bean
    Declarables orderEventsQueue() {
        return EventTopology.consumerQueue(
                OrderEventConsumer.CONSUMER_GROUP,
                OrderEventConsumer.ORDER_PLACED,
                OrderEventConsumer.ORDER_CANCELLED);
    }
}
