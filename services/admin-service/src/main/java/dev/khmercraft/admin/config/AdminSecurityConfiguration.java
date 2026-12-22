package dev.khmercraft.admin.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** §20.13 "AD": every admin route needs the ADMIN role; another role is {@code 403}, no token {@code 401}. */
@Configuration
public class AdminSecurityConfiguration {

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };
    private static final String[] ADMIN_READS = {
        "/api/admin/overview", "/api/v1/admin/overview", "/api/admin/sellers", "/api/v1/admin/sellers",
        "/api/admin/settings", "/api/v1/admin/settings",
    };
    private static final String[] ADMIN_WRITES = {
        "/api/admin/settings", "/api/v1/admin/settings",
    };

    @Bean
    ServiceHttpSecurity adminHttpSecurity() {
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(OPERATIONS).permitAll()
                        .requestMatchers(HttpMethod.GET, ADMIN_READS).hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, ADMIN_WRITES).hasRole("ADMIN")
                        .anyRequest().denyAll();
            }
        };
    }
}
