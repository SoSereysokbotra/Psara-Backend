package dev.khmercraft.notification.config;

import dev.khmercraft.common.domain.IdGenerator;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Shared platform beans for this service. Mirrors the reference-service pattern (P0). */
@Configuration
public class NotificationConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator idGenerator(Clock clock) {
        return new IdGenerator(clock);
    }
}
