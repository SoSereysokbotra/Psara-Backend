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
@EnableConfigurationProperties({
    GatewayProperties.class,
    LegacyUpstreamProperties.class,
    ServiceRouteProperties.class,
    SsrProxyProperties.class
})
public class GatewayConfiguration {

    /**
     * One route per service whose switch is on, for exactly the paths its contract publishes ({@link RouteTable},
     * spec §20.15, P13-T1). Paths are passed on unchanged: each service serves the legacy and the v1 prefix itself,
     * and the prefix selects the error format (ADR-0019, Q-60). Everything else, and every path of a service whose
     * switch is off, goes to the legacy upstream.
     * TODO(decision): exact contract paths instead of the §7.1 prefix rewrites. See Q-127 in
     * docs/decisions/open-questions.md.
     */
    @Bean
    RouteLocator gatewayRoutes(
            RouteLocatorBuilder builder,
            LegacyUpstreamProperties upstream,
            ServiceRouteProperties services,
            @Value("${khmercraft.gateway.reference-uri:http://localhost:8081}") String referenceUri) {
        RouteTable table = RouteTable.load();
        RouteLocatorBuilder.Builder routes = builder.routes()
                .route("reference-service", route -> route.path("/reference/**").uri(referenceUri));
        table.pathsByService().forEach((service, paths) -> {
            ServiceRouteProperties.Target target = services.routes().get(service);
            if (target == null) {
                throw new IllegalStateException("No khmercraft.gateway.routes." + service + " settings");
            }
            if (target.enabled()) {
                if (target.uri() == null || target.uri().isBlank()) {
                    throw new IllegalStateException("khmercraft.gateway.routes." + service + ".uri is required");
                }
                routes.route(service, route -> route.path(paths.toArray(String[]::new)).uri(target.uri()));
            }
        });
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
