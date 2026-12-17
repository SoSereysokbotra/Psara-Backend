package dev.khmercraft.gateway.config;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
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
    AuthRouteProperties.class,
    CatalogRouteProperties.class,
    StoreRouteProperties.class,
    CartRouteProperties.class,
    SsrProxyProperties.class
})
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

    /**
     * Catalog read paths (P2, ISS-019). Exact/single-segment GET matching avoids shadowing
     * /api/products/{id}/reviews (P8) and keeps product writes on legacy until P7.
     */
    private static final String[] CATALOG_READ_PATHS = {
        "/api/products", "/api/products/{idOrSlug}", "/api/products/{idOrSlug}/image",
        "/api/v1/products", "/api/v1/products/{idOrSlug}", "/api/v1/products/{idOrSlug}/image",
        "/api/categories", "/api/v1/categories"
    };

    /**
     * Store read paths (P3, ISS-019). Single-segment GET matching avoids shadowing other services'
     * sub-paths under /api/sellers/my-stores/{id}/* and keeps store writes on legacy until P7.
     */
    private static final String[] STORE_READ_PATHS = {
        "/api/sellers", "/api/v1/sellers",
        "/api/sellers/stores", "/api/sellers/stores/{idOrSlug}",
        "/api/v1/sellers/stores", "/api/v1/sellers/stores/{idOrSlug}",
        "/api/sellers/my-stores", "/api/sellers/my-stores/{storeId}",
        "/api/v1/sellers/my-stores", "/api/v1/sellers/my-stores/{storeId}",
        "/api/store-categories/stores/{idOrSlug}", "/api/v1/store-categories/stores/{idOrSlug}",
        "/api/store-categories/my-stores/{storeId}", "/api/v1/store-categories/my-stores/{storeId}",
        "/api/store-collections/stores/{idOrSlug}",
        "/api/store-collections/stores/{idOrSlug}/{collection}",
        "/api/v1/store-collections/stores/{idOrSlug}",
        "/api/v1/store-collections/stores/{idOrSlug}/{collection}"
    };

    /** Cart paths (P4, ISS-019). */
    private static final String[] CART_SERVICE_PATHS = {
        "/api/cart", "/api/cart/items", "/api/cart/items/{itemId}", "/api/cart/clear",
        "/api/v1/cart", "/api/v1/cart/items", "/api/v1/cart/items/{itemId}", "/api/v1/cart/clear"
    };

    @Bean
    RouteLocator gatewayRoutes(
            RouteLocatorBuilder builder,
            LegacyUpstreamProperties upstream,
            AuthRouteProperties auth,
            CatalogRouteProperties catalog,
            StoreRouteProperties store,
            CartRouteProperties cart,
            @Value("${khmercraft.gateway.reference-uri:http://localhost:8081}") String referenceUri) {
        RouteLocatorBuilder.Builder routes = builder.routes()
                .route("reference-service", route -> route.path("/reference/**").uri(referenceUri));
        if (auth.enabled()) {
            routes.route("auth-service", route -> route.path(AUTH_SERVICE_PATHS).uri(auth.uri()));
        }
        if (catalog.enabled()) {
            routes.route("catalog-service",
                    route -> route.method(HttpMethod.GET).and().path(CATALOG_READ_PATHS).uri(catalog.uri()));
        }
        if (store.enabled()) {
            routes.route("store-service",
                    route -> route.method(HttpMethod.GET).and().path(STORE_READ_PATHS).uri(store.uri()));
        }
        if (cart.enabled()) {
            routes.route("cart-service", route -> route.path(CART_SERVICE_PATHS).uri(cart.uri()));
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
