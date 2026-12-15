package dev.khmercraft.auth.config;

import dev.khmercraft.common.domain.IdGenerator;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@EnableConfigurationProperties({
        JwtSigningProperties.class,
        LoginLockoutProperties.class,
        OAuthProperties.class,
        RateLimitProperties.class})
public class AuthConfiguration {

    /** BR-50: BCrypt with cost 12; the cost is part of the stored hash, not configurable per request. */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator idGenerator(Clock clock) {
        return new IdGenerator(clock);
    }
}
