package dev.khmercraft.share.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** Share pages are public and read-only (§20.14): GET only, no account or cookie involved. */
@Configuration
public class ShareSecurityConfiguration {

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };
    private static final String[] SHARE_PAGES = {"/api/share/**", "/api/v1/share/**"};

    @Bean
    ServiceHttpSecurity shareHttpSecurity() {
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(OPERATIONS).permitAll()
                        .requestMatchers(HttpMethod.GET, SHARE_PAGES).permitAll()
                        .anyRequest().denyAll();
            }
        };
    }
}
