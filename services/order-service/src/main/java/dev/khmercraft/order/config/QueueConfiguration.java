package dev.khmercraft.order.config;

import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.order.event.PaymentEventConsumer;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QueueConfiguration {

    @Bean
    Declarables paymentEventsQueue() {
        return EventTopology.consumerQueue(
                PaymentEventConsumer.CONSUMER_GROUP,
                PaymentEventConsumer.PAYMENT_SUCCEEDED,
                PaymentEventConsumer.PAYMENT_FAILED,
                PaymentEventConsumer.PAYMENT_REFUNDED);
    }
}
