package dev.khmercraft.payout.config;

import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.payout.event.OrderDeliveredConsumer;
import dev.khmercraft.payout.event.PaymentRefundedConsumer;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class QueueConfiguration {

    @Bean
    Declarables orderDeliveredQueue() {
        return EventTopology.consumerQueue(OrderDeliveredConsumer.CONSUMER_GROUP, OrderDeliveredConsumer.ORDER_DELIVERED);
    }

    @Bean
    Declarables paymentRefundedQueue() {
        return EventTopology.consumerQueue(
                PaymentRefundedConsumer.CONSUMER_GROUP, PaymentRefundedConsumer.PAYMENT_REFUNDED);
    }
}
