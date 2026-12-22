package dev.khmercraft.promotion.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** §20.9: the homepage reads are public, campaign writes and {@code /admin/**} need ADMIN, the rest a caller. */
@Configuration
public class PromotionSecurityConfiguration {

    private static final String[] PUBLIC_READS = {
        "/api/promotions/active", "/api/promotions/campaigns", "/api/v1/promotions/active", "/api/v1/promotions/campaigns",
    };

    private static final String[] ADMIN_ROUTES = {
        "/api/promotions/admin/**", "/api/v1/promotions/admin/**",
        "/api/promotions/campaigns/**", "/api/v1/promotions/campaigns/**",
    };

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };

    @Bean
    ServiceHttpSecurity promotionHttpSecurity() {
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(OPERATIONS).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_READS).permitAll()
                        .requestMatchers(ADMIN_ROUTES).hasRole("ADMIN")
                        .anyRequest().authenticated();
            }
        };
    }
}
