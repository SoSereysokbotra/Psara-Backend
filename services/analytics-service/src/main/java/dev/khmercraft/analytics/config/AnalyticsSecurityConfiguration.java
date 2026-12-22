package dev.khmercraft.analytics.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/**
 * Seller analytics need the store's owner (else {@code 404}, A-7); the dashboard the SELLER role (§20.16 "S"); admin
 * analytics and reports the ADMIN role (else {@code 403}). A report download link carries its own signature (Q-121).
 */
@Configuration
public class AnalyticsSecurityConfiguration {

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };
    private static final String[] DOWNLOADS = {"/api/admin/reports/*/download", "/api/v1/admin/reports/*/download"};
    private static final String[] ADMIN_ROUTES = {"/api/admin/**", "/api/v1/admin/**"};
    private static final String[] SELLER_ROUTES = {"/api/seller/**", "/api/v1/seller/**"};

    @Bean
    ServiceHttpSecurity analyticsHttpSecurity() {
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(OPERATIONS).permitAll()
                        .requestMatchers(HttpMethod.GET, DOWNLOADS).permitAll()
                        .requestMatchers(ADMIN_ROUTES).hasRole("ADMIN")
                        .requestMatchers(SELLER_ROUTES).hasRole("SELLER")
                        .anyRequest().authenticated();
            }
        };
    }
}
