package dev.khmercraft.admin.config;

import dev.khmercraft.admin.consumer.AdminActionConsumer;
import dev.khmercraft.messaging.EventTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The queue of {@code admin.action.performed.v1}, with its dead-letter queue (Q-124). */
@Configuration
public class AuditQueueConfiguration {

    @Bean
    Declarables adminAuditQueue(@Value("${khmercraft.admin.audit-queue:admin.audit}") String queue) {
        return EventTopology.consumerQueue(queue, AdminActionConsumer.ADMIN_ACTION_PERFORMED);
    }
}
