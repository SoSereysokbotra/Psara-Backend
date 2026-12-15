package dev.khmercraft.security.testapp;

import static dev.khmercraft.security.TestTokens.claims;
import static dev.khmercraft.security.TestTokens.rs256;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.security.TestTokens;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Full servlet stack: auto-configuration, JWKS fetch over HTTP, permissive filter, method security
 * and dual-envelope 401/403 rendering.
 */
@SpringBootTest(classes = SecurityTestApplication.class)
@AutoConfigureMockMvc
class PlatformSecurityIntegrationTest {

    private static final RSAKey SIGNING_KEY = TestTokens.newKey("auth-2026-12");
    private static final RSAKey FOREIGN_KEY = TestTokens.newKey("auth-2026-12");
    private static HttpServer jwksServer;

    @Autowired
    private MockMvc mvc;

    @DynamicPropertySource
    static void jwtSettings(DynamicPropertyRegistry registry) throws IOException {
        startJwksServer();
        registry.add("khmercraft.security.jwt.issuer", () -> TestTokens.ISSUER);
        registry.add("khmercraft.security.jwt.audience", () -> TestTokens.AUDIENCE);
        registry.add("khmercraft.security.jwt.jwk-set-uri",
                () -> "http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/.well-known/jwks.json");
    }

    private static synchronized void startJwksServer() throws IOException {
        if (jwksServer != null) {
            return;
        }
        byte[] body = new JWKSet(SIGNING_KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwksServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        jwksServer.createContext("/.well-known/jwks.json", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        jwksServer.start();
    }

    @AfterAll
    static void stopJwksServer() {
        if (jwksServer != null) {
            jwksServer.stop(0);
        }
    }

    private static String token(String role) {
        return rs256(SIGNING_KEY, claims(role).build());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    // --- permissive HTTP layer -------------------------------------------------------------

    @Test
    void publicRouteIsReachableAnonymouslyAndCreatesNoSession() throws Exception {
        mvc.perform(get("/api/probe/public"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(true))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void invalidLegacyCookieOnPublicRouteContinuesAnonymously() throws Exception {
        mvc.perform(get("/api/probe/public").cookie(new Cookie("khmercraft_access", "legacy.hs256.token")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(true));
    }

    @Test
    void validTokenOnPublicRouteAuthenticates() throws Exception {
        mvc.perform(get("/api/probe/public").header("Authorization", bearer(token("BUYER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(false));
    }

    // --- CurrentUser ------------------------------------------------------------------------

    @Test
    void currentUserComesFromBearerToken() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = rs256(SIGNING_KEY, claims("BUYER").subject(userId.toString()).claim("ver", 3).build());

        mvc.perform(get("/api/probe/me").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andExpect(jsonPath("$.role").value("BUYER"))
                .andExpect(jsonPath("$.tokenVersion").value(3));
    }

    @Test
    void currentUserComesFromAccessCookie() throws Exception {
        mvc.perform(get("/api/probe/me").cookie(new Cookie("khmercraft_access", token("SELLER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("SELLER"));
    }

    @Test
    void bearerHeaderWinsOverCookie() throws Exception {
        mvc.perform(get("/api/probe/me")
                        .header("Authorization", bearer(token("SELLER")))
                        .cookie(new Cookie("khmercraft_access", token("BUYER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("SELLER"));
    }

    @Test
    void anonymousCallerOnAuthenticatedRouteGetsLegacy401() throws Exception {
        mvc.perform(get("/api/probe/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.error.message").value("Authentication required"))
                .andExpect(jsonPath("$.error.details").doesNotExist());
    }

    @Test
    void anonymousCallerOnV1RouteGetsProblemDetail401() throws Exception {
        mvc.perform(get("/api/v1/probe/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.instance").value("/api/v1/probe/me"));
    }

    // --- AccessTokenStatusCheck (P1-T10) -----------------------------------------------------

    private static String tokenWithVersion(int version) {
        return rs256(SIGNING_KEY, claims("BUYER").claim("ver", version).build());
    }

    @Test
    void staleTokenOnAuthenticatedRouteIsTokenStale() throws Exception {
        mvc.perform(get("/api/probe/me").header("Authorization", bearer(tokenWithVersion(SecurityTestApplication.STALE_VERSION))))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.error.code").value("TOKEN_STALE"));
    }

    @Test
    void staleTokenOnV1RouteIsProblemDetailTokenStale() throws Exception {
        mvc.perform(get("/api/v1/probe/me").cookie(new Cookie("khmercraft_access",
                        tokenWithVersion(SecurityTestApplication.STALE_VERSION))))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("TOKEN_STALE"));
    }

    @Test
    void staleTokenOnPublicRouteContinuesAnonymously() throws Exception {
        mvc.perform(get("/api/probe/public").header("Authorization", bearer(tokenWithVersion(SecurityTestApplication.STALE_VERSION))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(true));
    }

    @Test
    void revokedTokenIsTreatedAsUnverifiable() throws Exception {
        mvc.perform(get("/api/probe/me").header("Authorization", bearer(tokenWithVersion(SecurityTestApplication.REVOKED_VERSION))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
        mvc.perform(get("/api/probe/public").header("Authorization", bearer(tokenWithVersion(SecurityTestApplication.REVOKED_VERSION))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(true));
    }

    @Test
    void currentTokenPassesTheStatusCheck() throws Exception {
        mvc.perform(get("/api/probe/me").header("Authorization", bearer(tokenWithVersion(5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenVersion").value(5));
    }

    @Test
    void expiredTokenOnAuthenticatedRouteIs401() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JWTClaimsSet expired = claims("BUYER")
                .issueTime(Date.from(now.minus(30, ChronoUnit.MINUTES)))
                .expirationTime(Date.from(now.minus(5, ChronoUnit.MINUTES)))
                .build();

        mvc.perform(get("/api/probe/me").header("Authorization", bearer(rs256(SIGNING_KEY, expired))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void tokenSignedByAnotherKeyWithSameKidIs401() throws Exception {
        mvc.perform(get("/api/probe/me").header("Authorization", bearer(rs256(FOREIGN_KEY, claims("ADMIN").build()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void algNoneTokenIs401() throws Exception {
        mvc.perform(get("/api/probe/me").header("Authorization", bearer(TestTokens.unsigned(claims("ADMIN").build()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void algorithmConfusionTokenIs401() throws Exception {
        String forged = TestTokens.hs256WithPublicKey(SIGNING_KEY, claims("ADMIN").build());

        mvc.perform(get("/api/probe/admin").header("Authorization", bearer(forged)))
                .andExpect(status().isUnauthorized());
    }

    // --- @RequireRole -----------------------------------------------------------------------

    @Test
    void requiredRoleGrants() throws Exception {
        mvc.perform(get("/api/probe/seller").header("Authorization", bearer(token("SELLER"))))
                .andExpect(status().isOk());
    }

    @Test
    void wrongRoleGetsLegacy403() throws Exception {
        mvc.perform(get("/api/probe/seller").header("Authorization", bearer(token("BUYER"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    void wrongRoleOnV1GetsProblemDetail403() throws Exception {
        mvc.perform(get("/api/v1/probe/seller").header("Authorization", bearer(token("BUYER"))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void anonymousOnRoleRouteIs401NotForbidden() throws Exception {
        mvc.perform(get("/api/probe/seller"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void anyListedRoleGrants() throws Exception {
        mvc.perform(get("/api/probe/seller-or-admin").header("Authorization", bearer(token("ADMIN"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/probe/seller-or-admin").header("Authorization", bearer(token("BUYER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void typeLevelRoleAppliesAndMethodLevelOverridesIt() throws Exception {
        mvc.perform(get("/api/probe/admin").header("Authorization", bearer(token("ADMIN"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/probe/admin").header("Authorization", bearer(token("SELLER"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/probe/admin/buyer-override").header("Authorization", bearer(token("BUYER"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/probe/admin/buyer-override").header("Authorization", bearer(token("ADMIN"))))
                .andExpect(status().isForbidden());
    }
}
