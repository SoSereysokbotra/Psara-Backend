package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

/**
 * auth-service security chain per spec §8.2 (P1-T11). A security-layer 401 always carries
 * {@code WWW-Authenticate: Bearer}; a business 401 (for example a missing refresh cookie) does not,
 * which is how "the route is reachable" is told apart from "the route is blocked".
 */
class SecurityChainIT extends AbstractIntegrationTest {

    private static final List<String> PREFIXES = List.of("/auth", "/api/auth", "/api/v1/auth");
    private static final List<String> PUBLIC_POSTS = List.of(
            "/register", "/register-seller", "/login", "/refresh", "/logout",
            "/forgot-password", "/reset-password", "/verify-email", "/resend-code");
    private static final List<String> PUBLIC_GETS = List.of(
            "/google", "/google/callback", "/telegram", "/telegram/callback");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @LocalServerPort
    private int port;

    /** OAuth start/callback routes answer with a redirect; follow-none keeps the 302 visible. */
    private final RestTemplate noRedirect = createNoRedirect();

    @Test
    void everyPublicAuthRouteIsReachableAnonymouslyOnEveryPrefix() {
        for (String prefix : PREFIXES) {
            for (String route : PUBLIC_POSTS) {
                assertReachable(HttpMethod.POST, prefix + route);
            }
            for (String route : PUBLIC_GETS) {
                assertReachable(HttpMethod.GET, prefix + route);
            }
        }
    }

    @Test
    void infrastructureRoutesAreReachableAnonymously() {
        for (String path : List.of("/.well-known/jwks.json", "/actuator/health", "/actuator/health/liveness",
                "/actuator/info", "/actuator/prometheus")) {
            assertReachable(HttpMethod.GET, path);
        }
        assertThat(http.getForEntity("/.well-known/jwks.json", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.getForEntity("/actuator/health", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** §20.14: API docs are non-production only, so a service that sets nothing must not serve them. */
    @Test
    void apiDocsAreOffByDefault() {
        assertThat(http.getForEntity("/v3/api-docs", String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // Not on the §8.2 permit list, so these stop at the security layer.
        for (String path : List.of("/v3/api-docs.yaml", "/swagger-ui/index.html")) {
            assertThat(http.getForEntity(path, String.class).getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    /** §8.2 {@code anyRequest().authenticated()}: unlisted routes need a caller, even unimplemented ones. */
    @Test
    void unlistedRoutesNeedACaller() {
        for (String path : List.of("/auth/me", "/api/auth/me", "/auth/not-a-route", "/api/anything")) {
            ResponseEntity<Map> response = http.exchange(path, HttpMethod.GET, entity(null, null), Map.class);
            assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).as(path).isEqualTo("Bearer");
            assertThat(errorCode(response)).as(path).isEqualTo("INVALID_CREDENTIALS");
        }

        ResponseEntity<Map> versioned = http.exchange("/api/v1/auth/me", HttpMethod.GET, entity(null, null), Map.class);
        assertThat(versioned.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(versioned.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(versioned.getBody().get("code")).isEqualTo("INVALID_CREDENTIALS");
    }

    /** BUG-007: routing failures keep their real status instead of becoming 500. */
    @Test
    void routingFailuresKeepTheirStatus() {
        String buyer = accessToken("routing", null);

        ResponseEntity<String> unknown = http.exchange(
                "/auth/not-a-route", HttpMethod.GET, entity(null, buyer), String.class);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<String> wrongMethod = http.exchange("/auth/login", HttpMethod.GET, entity(null, null), String.class);
        assertThat(wrongMethod.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
    }

    @Test
    void adminRoutesNeedTheAdminRole() {
        ResponseEntity<Map> anonymous = http.exchange("/api/admin/users", HttpMethod.GET, entity(null, null), Map.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String buyer = accessToken("admin-buyer", null);
        for (String path : List.of("/api/admin/users", "/api/v1/admin/users")) {
            ResponseEntity<String> forbidden = http.exchange(path, HttpMethod.GET, entity(null, buyer), String.class);
            assertThat(forbidden.getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(forbidden.getBody()).as(path).contains("FORBIDDEN");
        }

        // An admin passes the route rule; the endpoints themselves arrive in P1-T14.
        String admin = accessToken("admin", "ADMIN");
        ResponseEntity<String> allowed = http.exchange("/api/admin/users", HttpMethod.GET, entity(null, admin), String.class);
        assertThat(allowed.getStatusCode()).isNotIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
    }

    @Test
    void securityHeadersFollowSpec82() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "nobody@example.dev");
        body.put("password", "Secret#123");
        HttpHeaders headers = http.postForEntity("/auth/login", entity(body, null), String.class).getHeaders();

        assertThat(headers.getFirst("Content-Security-Policy")).isEqualTo("default-src 'self'");
        assertThat(headers.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
    }

    private void assertReachable(HttpMethod method, String path) {
        HttpEntity<Map<String, Object>> request = method == HttpMethod.POST ? entity(new LinkedHashMap<>(), null) : entity(null, null);
        ResponseEntity<String> response = method == HttpMethod.GET
                ? noRedirect.exchange("http://localhost:" + port + path, method, request, String.class)
                : http.exchange(path, method, request, String.class);
        assertThat(response.getStatusCode()).as(method + " " + path).isNotEqualTo(HttpStatus.FORBIDDEN);
        if (response.getStatusCode() == HttpStatus.UNAUTHORIZED) {
            assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE))
                    .as(method + " " + path + " was blocked by the security layer")
                    .isNull();
        }
    }

    private static RestTemplate createNoRedirect() {
        RestTemplate template = new RestTemplate(new JdkClientHttpRequestFactory());
        template.setErrorHandler(new ResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) throws IOException {
                return false;
            }

            @Override
            public void handleError(ClientHttpResponse response) throws IOException {
                // Status is asserted by the caller; a 4xx must not throw here.
            }
        });
        return template;
    }

    private String accessToken(String prefix, String role) {
        String email = prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
        Map<String, Object> register = new LinkedHashMap<>();
        register.put("name", "Sokha");
        register.put("email", email);
        register.put("password", "Secret#123");
        register.put("confirmPassword", "Secret#123");
        assertThat(http.postForEntity("/auth/register", entity(register, null), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        if (role != null) {
            jdbcTemplate.update("UPDATE users SET role = ? WHERE email = ?", role, email);
        }
        Map<String, Object> login = new LinkedHashMap<>();
        login.put("email", email);
        login.put("password", "Secret#123");
        ResponseEntity<Map> response = http.postForEntity("/auth/login", entity(login, null), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return String.valueOf(response.getBody().get("accessToken"));
    }

    private static HttpEntity<Map<String, Object>> entity(Map<String, Object> body, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        return new HttpEntity<>(body, headers);
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }
}
