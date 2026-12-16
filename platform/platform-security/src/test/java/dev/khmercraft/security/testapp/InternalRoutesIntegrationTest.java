package dev.khmercraft.security.testapp;

import static dev.khmercraft.security.TestTokens.claims;
import static dev.khmercraft.security.TestTokens.rs256;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import dev.khmercraft.security.ServiceHttpSecurity;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.security.TestTokens;
import dev.khmercraft.security.jwt.PlatformJwtDecoders;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** ADR-0025: {@code /internal/**} opens for a service token only, even where the service permits every route. */
class InternalRoutesIntegrationTest {

    private static final RSAKey KEY = TestTokens.newKey("internal-test");
    private static final String SECRET = "integration-test-secret-with-enough-bytes";

    @TestConfiguration
    static class Application {

        @Bean
        JwtDecoder internalTestDecoder() throws JOSEException {
            return PlatformJwtDecoders.fromPublicKey(KEY.toRSAPublicKey(), TestTokens.ISSUER, TestTokens.AUDIENCE);
        }

        @Bean
        ServiceHttpSecurity everythingOpen() {
            return new ServiceHttpSecurity() {
                @Override
                public void authorize(AuthorizeHttpRequestsConfigurer<HttpSecurity>
                        .AuthorizationManagerRequestMatcherRegistry routes) {
                    routes.anyRequest().permitAll();
                }
            };
        }

        @RestController
        static class InternalProbeController {

            @GetMapping("/internal/probe")
            Map<String, Object> probe() {
                return Map.of("ok", true);
            }
        }
    }

    private static String mint(String audience) {
        return new ServiceTokens("store-service", SECRET, Clock.systemUTC()).mint(audience);
    }

    @Nested
    @SpringBootTest(classes = {SecurityTestApplication.class, Application.class})
    @AutoConfigureMockMvc
    @TestPropertySource(properties = {
            "spring.application.name=probe-service",
            "khmercraft.security.service-token.secret=" + SECRET,
            "khmercraft.security.jwt.issuer=" + TestTokens.ISSUER,
            "khmercraft.security.jwt.audience=" + TestTokens.AUDIENCE,
            "khmercraft.security.jwt.jwk-set-uri=http://127.0.0.1:1/unused"})
    class WithASecret {

        @Autowired
        private MockMvc mvc;

        @Test
        void aServiceTokenOpensTheRoute() throws Exception {
            mvc.perform(get("/internal/probe").header(ServiceTokens.HEADER, mint("probe-service")))
                    .andExpect(status().isOk());
        }

        @Test
        void noTokenAndATokenForAnotherServiceAreRefused() throws Exception {
            mvc.perform(get("/internal/probe"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
            mvc.perform(get("/internal/probe").header(ServiceTokens.HEADER, mint("auth-service")))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void aUserTokenIsRefusedWhateverTheRole() throws Exception {
            mvc.perform(get("/internal/probe")
                            .header("Authorization", "Bearer " + rs256(KEY, claims("ADMIN").build())))
                    .andExpect(status().isForbidden());
        }

        @Test
        void aServiceTokenIsNotAUser() throws Exception {
            mvc.perform(get("/api/probe/me").header(ServiceTokens.HEADER, mint("probe-service")))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/api/probe/me").header("Authorization", "Bearer " + mint("probe-service")))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @SpringBootTest(classes = {SecurityTestApplication.class, Application.class})
    @AutoConfigureMockMvc
    @TestPropertySource(properties = {
            "spring.application.name=probe-service",
            "khmercraft.security.jwt.issuer=" + TestTokens.ISSUER,
            "khmercraft.security.jwt.audience=" + TestTokens.AUDIENCE,
            "khmercraft.security.jwt.jwk-set-uri=http://127.0.0.1:1/unused"})
    class WithoutASecret {

        @Autowired
        private MockMvc mvc;

        @Test
        void theRouteStaysShut() throws Exception {
            mvc.perform(get("/internal/probe").header(ServiceTokens.HEADER, mint("probe-service")))
                    .andExpect(status().isUnauthorized());
        }
    }
}
