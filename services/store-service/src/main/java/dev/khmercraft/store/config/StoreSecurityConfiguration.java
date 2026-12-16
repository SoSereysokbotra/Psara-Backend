package dev.khmercraft.store.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** The public reads of §20.2, §20.7 and §20.8 and the operational endpoints are open; the rest needs a caller. */
@Configuration
public class StoreSecurityConfiguration {

    private static final String[] PUBLIC_READS = {
        "/api/sellers", "/api/sellers/stores", "/api/sellers/stores/{idOrSlug}",
        "/api/v1/sellers", "/api/v1/sellers/stores", "/api/v1/sellers/stores/{idOrSlug}",
        "/api/store-categories/stores/{idOrSlug}", "/api/v1/store-categories/stores/{idOrSlug}",
        "/api/store-collections/stores/**", "/api/v1/store-collections/stores/**",
    };

    /** Documentation endpoints exist only where API_DOCS_ENABLED or SWAGGER_UI_ENABLED is set. */
    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };

    @Bean
    ServiceHttpSecurity storeHttpSecurity() {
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
