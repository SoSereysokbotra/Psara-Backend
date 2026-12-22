package dev.khmercraft.payout.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** Every payout route needs a caller; {@code /admin/**} needs ADMIN (§20.12). */
@Configuration
public class PayoutSecurityConfiguration {

    private static final String[] ADMIN_ROUTES = {"/api/payouts/admin/**", "/api/v1/payouts/admin/**"};

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };

    @Bean
    ServiceHttpSecurity payoutHttpSecurity() {
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(OPERATIONS).permitAll()
                        .requestMatchers(ADMIN_ROUTES).hasRole("ADMIN")
                        .anyRequest().authenticated();
            }
        };
    }
}
