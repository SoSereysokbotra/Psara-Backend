package dev.khmercraft.security;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;

/**
 * Optional per-service route rules for the platform security chain (SECURITY_ARCHITECTURE §3.1, §13;
 * added in P1-T11 so auth-service can apply spec §8.2). Declare at most one bean.
 *
 * <p>Without a bean the chain keeps its P0 default: every route reachable, protection by
 * {@code CurrentUser} and {@link RequireRole} per endpoint. With a bean, {@link #authorize} owns the
 * route table and <b>must finish with an {@code anyRequest()} rule</b>. Everything else stays platform
 * owned and is not overridable here: RS256 verification, the permissive token filter (an invalid token
 * is anonymous, never an error by itself), the dual-envelope {@code 401}/{@code 403} writer, stateless
 * sessions and the CSRF stance.
 */
public interface ServiceHttpSecurity {

    /** Route-level rules, ending with {@code anyRequest()}. */
    void authorize(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry routes);

    /** Extra response headers on top of Spring Security's defaults. Nothing by default. */
    default void headers(HeadersConfigurer<HttpSecurity> headers) {
    }
}
