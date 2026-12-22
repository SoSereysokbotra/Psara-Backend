package dev.khmercraft.analytics.config;

import dev.khmercraft.analytics.service.AnalyticsIntake;
import dev.khmercraft.messaging.EventTopology;
import org.springframework.amqp.core.Declarables;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The {@code analytics.domain-events} queue (P12-T7), bound on every type {@link AnalyticsIntake#HANDLED} lists, with
 * its DLQ. The queue name is also the consumer group of the {@code processed_events} claim.
 */
@Configuration
public class QueueConfiguration {

    @Bean
    Declarables analyticsEventsQueue(@Value("${khmercraft.analytics.events-queue:analytics.domain-events}") String queue) {
        return EventTopology.consumerQueue(queue, AnalyticsIntake.HANDLED.stream().sorted().toArray(String[]::new));
    }
}
