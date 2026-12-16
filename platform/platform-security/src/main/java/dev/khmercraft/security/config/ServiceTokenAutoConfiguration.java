package dev.khmercraft.security.config;

import dev.khmercraft.security.ServiceTokens;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * {@link ServiceTokens} for services that call, or are called on, {@code /internal/**} (ADR-0025). Apart
 * from {@link PlatformSecurityAutoConfiguration}, because a job without a web server can be a caller too.
 */
@AutoConfiguration
@ConditionalOnProperty("khmercraft.security.service-token.secret")
public class ServiceTokenAutoConfiguration {

    @Bean
    public ServiceTokens serviceTokens(
            @Value("${spring.application.name:}") String serviceName,
            @Value("${khmercraft.security.service-token.secret}") String secret) {
        return new ServiceTokens(serviceName, secret, Clock.systemUTC());
    }
}
