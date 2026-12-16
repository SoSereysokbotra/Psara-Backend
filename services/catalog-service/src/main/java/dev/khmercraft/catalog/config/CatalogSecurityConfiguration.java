package dev.khmercraft.catalog.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;

/** The public reads of §20.2 and the operational endpoints are open; everything else needs a caller. */
@Configuration
public class CatalogSecurityConfiguration {

    private static final String[] PUBLIC_READS = {
        "/api/products", "/api/products/{idOrSlug}", "/api/products/{idOrSlug}/image",
        "/api/v1/products", "/api/v1/products/{idOrSlug}", "/api/v1/products/{idOrSlug}/image",
        "/api/categories", "/api/v1/categories",
    };

    /** Documentation endpoints exist only where API_DOCS_ENABLED or SWAGGER_UI_ENABLED is set. */
    private static final String[] OPERATIONS = {
        "/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error",
        "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui/**", "/swagger-ui.html",
    };

    @Bean
    ServiceHttpSecurity catalogHttpSecurity() {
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
