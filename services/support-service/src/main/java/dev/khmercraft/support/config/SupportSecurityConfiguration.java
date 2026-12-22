package dev.khmercraft.support.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/**
 * §20.11: the seller routes need a signed-in caller who owns the store (else {@code 404}, A-7), a buyer case
 * any signed-in caller, and the case queue under {@code /api/admin} the ADMIN role (else {@code 403}).
 */
@Configuration
public class SupportSecurityConfiguration {

    private static final String[] ADMIN_ROUTES = {"/api/admin/**", "/api/v1/admin/**"};

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };

    @Bean
    ServiceHttpSecurity supportHttpSecurity() {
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
