package dev.khmercraft.gateway.config;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

@Configuration
@EnableConfigurationProperties({GatewayProperties.class, LegacyUpstreamProperties.class, AuthRouteProperties.class})
public class GatewayConfiguration {

    /**
     * Everything auth-service owns (spec §20.15, §20.13, §20.16). Paths are passed on unchanged: the
     * service serves each prefix itself, and the prefix selects the error format (ADR-0019).
     * TODO(decision): pass through instead of the §7.1 rewrite. See Q-60 in docs/decisions/open-questions.md.
     */
    private static final String[] AUTH_SERVICE_PATHS = {
        "/auth/**", "/api/auth/**", "/api/v1/auth/**",
        "/api/addresses/**", "/api/v1/addresses/**",
        "/api/wishlist/**", "/api/v1/wishlist/**", "/api/v1/users/me/wishlist/**",
        "/api/admin/users/**", "/api/v1/admin/users/**"
    };

    @Bean
    RouteLocator gatewayRoutes(
            RouteLocatorBuilder builder,
            LegacyUpstreamProperties upstream,
            AuthRouteProperties auth,
            @Value("${khmercraft.gateway.reference-uri:http://localhost:8081}") String referenceUri) {
        RouteLocatorBuilder.Builder routes = builder.routes()
                .route("reference-service", route -> route.path("/reference/**").uri(referenceUri));
        if (auth.enabled()) {
            routes.route("auth-service", route -> route.path(AUTH_SERVICE_PATHS).uri(auth.uri()));
        }
        // Last: the catch-all must not shadow a service route.
        return routes.route("legacy-default", route -> route.path("/**").uri(upstream.getUri())).build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(GatewayProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOriginPatterns(properties.getAllowedOrigins());
        cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PATCH", "PUT", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Content-Type", "Authorization", "Idempotency-Key", "X-Correlation-ID"));
        cors.setExposedHeaders(List.of("X-Correlation-ID", "Retry-After"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    @Bean
    CorsWebFilter corsWebFilter(CorsConfigurationSource source) {
        return new CorsWebFilter(source);
    }

    @Bean
    SecurityWebFilterChain gatewaySecurityWebFilterChain(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
                .build();
    }
}
