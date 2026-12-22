package dev.khmercraft.review.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** Public product review reads are open (§20.6); all writes and seller views require authentication. */
@Configuration
public class ReviewSecurityConfiguration {

    private static final String[] PUBLIC_READS = {
        "/api/products/{id}/reviews", "/api/v1/products/{id}/reviews",
    };

    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };

    @Bean
    ServiceHttpSecurity reviewHttpSecurity() {
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(HttpMethod.GET, PUBLIC_READS).permitAll()
                        .requestMatchers(OPERATIONS).permitAll()
                        .anyRequest().authenticated();
            }
        };
    }
}
