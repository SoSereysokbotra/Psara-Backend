package dev.khmercraft.auth.config;

import dev.khmercraft.security.ServiceHttpSecurity;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

/**
 * auth-service route rules and headers per spec §8.2 (P1-T11), on the platform chain through
 * {@link ServiceHttpSecurity}: listed routes are public, {@code admin} paths need {@code ADMIN}, and
 * <b>everything else needs a caller</b>. Token verification, the permissive filter (a stale or invalid
 * token on a public route is simply anonymous), the dual-envelope 401/403 writer and the CSRF stance
 * stay platform-owned.
 *
 * <p>Every auth path exists under {@code /auth}, {@code /api/auth} and {@code /api/v1/auth} (C-1), so
 * each public auth route is permitted on all three.
 */
@Configuration
public class AuthHttpSecurity {

    /** Auth routes the §5 route table marks public (§8.2 omits {@code register-seller}; see Q-51). */
    static final List<String> PUBLIC_AUTH_ROUTES = List.of(
            "/register",
            "/register-seller",
            "/login",
            "/refresh",
            "/logout",
            "/forgot-password",
            "/reset-password",
            "/verify-email",
            "/resend-code",
            "/google",
            "/google/**",
            "/telegram",
            "/telegram/**");

    static final List<String> AUTH_PREFIXES = List.of("/auth", "/api/auth", "/api/v1/auth");

    /**
     * Infrastructure routes. §8.2 lists {@code /actuator/health} and {@code /v3/api-docs/**}; the JWKS,
     * health probe groups, info, Prometheus scrape and the servlet error page are added (Q-51).
     */
    static final List<String> PUBLIC_INFRASTRUCTURE_ROUTES = List.of(
            "/.well-known/jwks.json",
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            "/actuator/prometheus",
            "/v3/api-docs/**",
            "/error");

    static final List<String> ADMIN_ROUTES = List.of("/api/admin/**", "/api/v1/admin/**");

    @Bean
    ServiceHttpSecurity authServiceHttpSecurity() {
        String[] publicRoutes = publicRoutes().toArray(String[]::new);
        String[] adminRoutes = ADMIN_ROUTES.toArray(String[]::new);
        return new ServiceHttpSecurity() {
            @Override
            public void authorize(
                    AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes) {
                routes.requestMatchers(publicRoutes).permitAll()
                        .requestMatchers(adminRoutes).hasRole("ADMIN")
                        .anyRequest().authenticated();
            }

            @Override
            public void headers(HeadersConfigurer<HttpSecurity> headers) {
                headers.contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'"))
                        .frameOptions(HeadersConfigurer.FrameOptionsConfig::deny)
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER));
            }
        };
    }

    static List<String> publicRoutes() {
        List<String> routes = new ArrayList<>();
        for (String prefix : AUTH_PREFIXES) {
            for (String route : PUBLIC_AUTH_ROUTES) {
                routes.add(prefix + route);
            }
        }
        routes.addAll(PUBLIC_INFRASTRUCTURE_ROUTES);
        return List.copyOf(routes);
    }
}
