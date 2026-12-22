package dev.khmercraft.promotion.config;

import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.promotion.event.PaymentSucceededConsumer;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QueueConfiguration {

    @Bean
    Declarables paymentSucceededQueue() {
        return EventTopology.consumerQueue(
                PaymentSucceededConsumer.CONSUMER_GROUP, PaymentSucceededConsumer.PAYMENT_SUCCEEDED);
    }
}
