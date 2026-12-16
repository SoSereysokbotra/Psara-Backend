package dev.khmercraft.security.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.api.error.ErrorResponseRenderer;
import dev.khmercraft.security.AccessTokenStatusCheck;
import dev.khmercraft.security.RequireRole;
import dev.khmercraft.security.ServiceHttpSecurity;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.security.jwt.PlatformJwtAuthenticationConverter;
import dev.khmercraft.security.jwt.PlatformJwtDecoders;
import dev.khmercraft.security.jwt.PlatformJwtProperties;
import dev.khmercraft.security.web.AccessTokenResolver;
import dev.khmercraft.security.web.CurrentUserArgumentResolver;
import dev.khmercraft.security.web.PermissiveAccessTokenFilter;
import dev.khmercraft.security.web.SecurityErrorResponseWriter;
import java.util.List;
import org.springframework.aop.Advisor;
import org.springframework.aop.Pointcut;
import org.springframework.aop.support.ComposablePointcut;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.method.AuthorizationInterceptorsOrder;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Servlet resource-server configuration shared by every domain service (spec §11.5, P0-T5).
 *
 * <ul>
 *   <li>Stateless; RS256-pinned JWT verification against the auth-service JWKS
 *       ({@link PlatformJwtDecoders}); startup fails if {@code khmercraft.security.jwt.*} is missing.
 *   <li>Permissive HTTP layer: every route is reachable anonymously; authorisation is declared per
 *       endpoint with {@link RequireRole} or {@code @PreAuthorize} (method security is enabled).
 *   <li>{@code /internal/**} opens only for another service ({@link ServiceTokens}, ADR-0025), before any
 *       rule of the service itself; without a configured secret it stays shut.
 *   <li>{@code 401}/{@code 403} rendered through the ADR-0019 dual envelope.
 * </ul>
 *
 * <p>Inert in reactive applications (the gateway); it reuses {@link PlatformJwtDecoders}'
 * validator with its own reactive decoder.
 */
@AutoConfiguration(before = {
        SecurityAutoConfiguration.class,
        UserDetailsServiceAutoConfiguration.class,
        OAuth2ResourceServerAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(PlatformJwtProperties.class)
@EnableWebSecurity
@EnableMethodSecurity
public class PlatformSecurityAutoConfiguration {

    private static final RequestMatcher INTERNAL_ROUTES =
            PathPatternRequestMatcher.withDefaults().matcher("/internal/**");

    /** Overridable only so tests can verify against a local key; any override must come from {@link PlatformJwtDecoders}. */
    @Bean
    @ConditionalOnMissingBean
    public JwtDecoder platformJwtDecoder(PlatformJwtProperties properties) {
        return PlatformJwtDecoders.fromJwkSetUri(properties);
    }

    @Bean
    public SecurityErrorResponseWriter securityErrorResponseWriter(ObjectProvider<ObjectMapper> objectMapper) {
        return new SecurityErrorResponseWriter(new ErrorResponseRenderer(), objectMapper.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    public SecurityFilterChain platformSecurityFilterChain(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            SecurityErrorResponseWriter errorWriter,
            ObjectProvider<AccessTokenStatusCheck> statusChecks,
            ObjectProvider<ServiceHttpSecurity> serviceRules,
            ObjectProvider<ServiceTokens> serviceTokens) throws Exception {
        List<ServiceHttpSecurity> declaredRules = serviceRules.orderedStream().toList();
        if (declaredRules.size() > 1) {
            // Never pick one silently: an ignored rule set would fall back to permitAll.
            throw new IllegalStateException("At most one ServiceHttpSecurity bean may be declared, found "
                    + declaredRules.size());
        }
        ServiceHttpSecurity rules = declaredRules.isEmpty() ? null : declaredRules.get(0);
        ServiceTokens tokens = serviceTokens.getIfAvailable();
        JwtAuthenticationProvider jwtProvider = new JwtAuthenticationProvider(jwtDecoder);
        jwtProvider.setJwtAuthenticationConverter(new PlatformJwtAuthenticationConverter());
        PermissiveAccessTokenFilter tokenFilter = new PermissiveAccessTokenFilter(
                new ProviderManager(jwtProvider),
                new AccessTokenResolver(),
                statusChecks.orderedStream().toList());

        http
                // Stateless bearer/cookie API: no server session, no saved requests, no login pages.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // Synchronizer-token CSRF is off by design, not by default: cookie-authenticated
                // mutations are protected by SameSite cookies plus the same-origin check at the
                // gateway (SECURITY_ARCHITECTURE §2, P0-T12). Tracked as TD-009 until that check exists.
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterAt(tokenFilter, BearerTokenAuthenticationFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(errorWriter)
                        .accessDeniedHandler(errorWriter))
                .headers(headers -> {
                    if (rules != null) {
                        rules.headers(headers);
                    }
                })
                .authorizeHttpRequests(requests -> {
                    requests.requestMatchers(INTERNAL_ROUTES).access((caller, request) ->
                            new AuthorizationDecision(tokens != null && tokens.verify(
                                    request.getRequest().getHeader(ServiceTokens.HEADER)).isPresent()));
                    if (rules != null) {
                        // The service owns the route table (and ends it with anyRequest()); see ServiceHttpSecurity.
                        rules.authorize(requests);
                    } else {
                        // P0 default: route-level rules live on the endpoints (CurrentUser / @RequireRole).
                        requests.anyRequest().permitAll();
                    }
                });
        return http.build();
    }

    /** {@link RequireRole} enforcement, ordered with {@code @PreAuthorize} (before transactions). */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    public static Advisor requireRoleAuthorizationAdvisor() {
        Pointcut pointcut = new ComposablePointcut(new AnnotationMatchingPointcut(null, RequireRole.class, true))
                .union(new AnnotationMatchingPointcut(RequireRole.class, true));
        AuthorizationManagerBeforeMethodInterceptor interceptor =
                new AuthorizationManagerBeforeMethodInterceptor(pointcut, new RequireRoleAuthorizationManager());
        interceptor.setOrder(AuthorizationInterceptorsOrder.PRE_AUTHORIZE.getOrder());
        return interceptor;
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(WebMvcConfigurer.class)
    static class CurrentUserMvcConfiguration implements WebMvcConfigurer {

        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
            resolvers.add(new CurrentUserArgumentResolver());
        }
    }
}
