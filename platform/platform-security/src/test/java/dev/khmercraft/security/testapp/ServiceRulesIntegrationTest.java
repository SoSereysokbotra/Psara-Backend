package dev.khmercraft.security.testapp;

import static dev.khmercraft.security.TestTokens.claims;
import static dev.khmercraft.security.TestTokens.rs256;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import dev.khmercraft.security.ServiceHttpSecurity;
import dev.khmercraft.security.TestTokens;
import dev.khmercraft.security.jwt.PlatformJwtDecoders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A service rule set on the platform chain (P1-T11): route-level {@code authenticated()} default,
 * role matcher, permitted routes, extra headers — all rendered by the platform's dual-envelope writer.
 */
@SpringBootTest(
        classes = {SecurityTestApplication.class, ServiceRulesIntegrationTest.Rules.class},
        properties = {
                "khmercraft.security.jwt.issuer=" + TestTokens.ISSUER,
                "khmercraft.security.jwt.audience=" + TestTokens.AUDIENCE,
                "khmercraft.security.jwt.jwk-set-uri=http://127.0.0.1:1/unused"
        })
@AutoConfigureMockMvc
class ServiceRulesIntegrationTest {

    private static final RSAKey KEY = TestTokens.newKey("rules-test");

    @Autowired
    private MockMvc mvc;

    @TestConfiguration
    static class Rules {

        @Bean
        JwtDecoder rulesTestDecoder() throws JOSEException {
            return PlatformJwtDecoders.fromPublicKey(KEY.toRSAPublicKey(), TestTokens.ISSUER, TestTokens.AUDIENCE);
        }

        @Bean
        ServiceHttpSecurity rules() {
            return new ServiceHttpSecurity() {
                @Override
                public void authorize(
                        org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer<
                                org.springframework.security.config.annotation.web.builders.HttpSecurity>
                                .AuthorizationManagerRequestMatcherRegistry routes) {
                    routes.requestMatchers("/api/probe/public", "/api/v1/probe/public").permitAll()
                            .requestMatchers("/api/probe/admin/**").hasRole("ADMIN")
                            .anyRequest().authenticated();
                }

                @Override
                public void headers(
                        org.springframework.security.config.annotation.web.configurers.HeadersConfigurer<
                                org.springframework.security.config.annotation.web.builders.HttpSecurity> headers) {
                    headers.contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'"));
                }
            };
        }
    }

    private static String bearer(String role) {
        return "Bearer " + rs256(KEY, claims(role).build());
    }

    @Test
    void permittedRouteStaysOpen() throws Exception {
        mvc.perform(get("/api/probe/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(true));
    }

    @Test
    void everyOtherRouteNeedsACallerEvenWithoutAnEndpoint() throws Exception {
        mvc.perform(get("/api/probe/nowhere"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
        mvc.perform(get("/api/v1/probe/nowhere"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void staleTokenOnARouteRuleIsTokenStale() throws Exception {
        String stale = rs256(KEY, claims("BUYER").claim("ver", SecurityTestApplication.STALE_VERSION).build());

        mvc.perform(get("/api/probe/me").header("Authorization", "Bearer " + stale))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));
    }

    @Test
    void roleMatcherAnswersForbiddenForTheWrongRole() throws Exception {
        mvc.perform(get("/api/probe/admin").header("Authorization", bearer("BUYER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        mvc.perform(get("/api/probe/admin").header("Authorization", bearer("ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void serviceHeadersAreAdded() throws Exception {
        mvc.perform(get("/api/probe/public"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'self'"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }
}
