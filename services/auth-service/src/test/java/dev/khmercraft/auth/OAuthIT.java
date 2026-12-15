package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.auth.service.OAuthHttpClient;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.net.URI;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Google and Telegram sign-in (spec §8.4, §20.1): signed state, safe returnUrl, provider failure
 * redirects, account linking, suspension rejection and cookie issuance. The provider HTTP boundary
 * is mocked, so no real credentials or network calls are involved.
 */
@TestPropertySource(properties = {
    "khmercraft.oauth.google.client-id=test-google-client",
    "khmercraft.oauth.google.client-secret=test-google-secret",
    "khmercraft.oauth.google.redirect-uri=http://localhost:8082/auth/google/callback",
    "khmercraft.oauth.telegram.client-id=test-telegram-client",
    "khmercraft.oauth.telegram.client-secret=test-telegram-secret",
    "khmercraft.oauth.telegram.redirect-uri=http://localhost:8082/auth/telegram/callback"
})
class OAuthIT extends AbstractIntegrationTest {

    private static final String WEB_URL = "http://localhost:4200";
    private static final String TELEGRAM_ISSUER = "https://oauth.telegram.org";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @LocalServerPort
    private int port;

    @MockitoBean
    private OAuthHttpClient oauthHttpClient;

    private RestTemplate noRedirect;
    private RSAKey telegramKey;

    @BeforeEach
    void setUp() throws Exception {
        noRedirect = new RestTemplate(new JdkClientHttpRequestFactory());
        telegramKey = new RSAKeyGenerator(2048).keyID("tg-test-key").generate();
    }

    @Test
    void googleStartRedirectsWithClientIdRedirectUriAndSignedState() {
        ResponseEntity<Void> start = get("/auth/google?returnUrl=/checkout");

        assertThat(start.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        URI location = start.getHeaders().getLocation();
        assertThat(location).isNotNull();
        assertThat(location.getHost()).isEqualTo("accounts.google.com");
        assertThat(queryParam(location, "client_id")).isEqualTo("test-google-client");
        assertThat(queryParam(location, "redirect_uri"))
                .isEqualTo("http://localhost:8082/auth/google/callback");
        assertThat(queryParam(location, "response_type")).isEqualTo("code");
        assertThat(queryParam(location, "state")).isNotBlank();
    }

    @Test
    @SuppressWarnings("unchecked")
    void googleCallbackCreatesAVerifiedBuyerAndStartsASession() {
        stubGoogle("code-new", "google-sub-new", "New.User@Example.com", true, "New User");

        ResponseEntity<Void> callback = googleCallback("code-new", googleState("/checkout"));

        assertThat(callback.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create(WEB_URL + "/checkout"));
        String access = cookie(callback, "khmercraft_access");
        cookie(callback, "khmercraft_refresh");

        UUID userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?", UUID.class, "new.user@example.com");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT role FROM users WHERE id = ?", String.class, userId)).isEqualTo("BUYER");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT email_verified FROM users WHERE id = ?", Boolean.class, userId)).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM oauth_accounts WHERE provider = 'GOOGLE' AND subject = ?",
                Integer.class, "google-sub-new")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'user.registered.v1'
                """, Integer.class, userId)).isEqualTo(1);

        // The issued cookie is a working session for the new account.
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "khmercraft_access=" + access);
        ResponseEntity<Map> me = http.exchange(
                "/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> user = (Map<String, Object>) me.getBody().get("user");
        assertThat(String.valueOf(user.get("email"))).isEqualTo("new.user@example.com");
    }

    @Test
    void repeatingTheGoogleCallbackReusesTheLinkedAccount() {
        stubGoogle("code-repeat-1", "google-sub-repeat", "repeat@example.com", true, "Repeat");
        assertThat(googleCallback("code-repeat-1", googleState("/checkout")).getStatusCode())
                .isEqualTo(HttpStatus.FOUND);

        stubGoogle("code-repeat-2", "google-sub-repeat", "repeat@example.com", true, "Repeat");
        assertThat(googleCallback("code-repeat-2", googleState("/")).getStatusCode())
                .isEqualTo(HttpStatus.FOUND);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE email = ?", Integer.class, "repeat@example.com"))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM oauth_accounts WHERE provider = 'GOOGLE' AND subject = ?
                """, Integer.class, "google-sub-repeat")).isEqualTo(1);
    }

    @Test
    void googleLinksAnExistingVerifiedEmailInsteadOfCreatingADuplicate() {
        String email = uniqueEmail("existing-google");
        UUID existing = register(email);
        stubGoogle("code-existing", "google-sub-existing", email.toUpperCase(), true, "Existing Buyer");

        ResponseEntity<Void> callback = googleCallback("code-existing", googleState("/"));

        assertThat(callback.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT user_id FROM oauth_accounts WHERE provider = 'GOOGLE' AND subject = ?
                """, UUID.class, "google-sub-existing")).isEqualTo(existing);
    }

    @Test
    void aTamperedGoogleStateIsRejectedWithoutCallingTheProvider() {
        String state = googleState("/checkout");
        char last = state.charAt(state.length() - 1);
        // 'E', not 'B': the last character has two unused bits, so 'A' and 'B' decode to the same bytes.
        String tampered = state.substring(0, state.length() - 1) + (last == 'A' ? 'E' : 'A');

        ResponseEntity<Void> callback = googleCallback("code-tampered", tampered);

        assertThat(callback.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create("/login?oauthError=google"));
        assertThat(callback.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
        verify(oauthHttpClient, never()).exchangeGoogleCode(anyString(), any());
    }

    @Test
    void anUnsafeReturnUrlFallsBackToTheSiteRoot() {
        String state = googleState("//evil.example/steal");
        stubGoogle("code-unsafe", "google-sub-unsafe", uniqueEmail("unsafe"), true, "Unsafe");

        ResponseEntity<Void> callback = googleCallback("code-unsafe", state);

        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create(WEB_URL + "/"));
    }

    @Test
    void anUnverifiedGoogleEmailRedirectsToTheLoginError() {
        stubGoogle("code-unverified", "google-sub-unverified", "unverified@example.com", false, "Unverified");

        ResponseEntity<Void> callback = googleCallback("code-unverified", googleState("/"));

        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create("/login?oauthError=google"));
        assertThat(callback.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE email = ?", Integer.class, "unverified@example.com"))
                .isZero();
    }

    @Test
    void aSuspendedGoogleAccountCannotSignIn() {
        String email = uniqueEmail("suspended-google");
        UUID userId = register(email);
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", userId);
        stubGoogle("code-suspended", "google-sub-suspended", email, true, "Suspended");

        ResponseEntity<Void> callback = googleCallback("code-suspended", googleState("/"));

        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create("/login?oauthError=google"));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM oauth_accounts WHERE provider = 'GOOGLE' AND subject = ?
                """, Integer.class, "google-sub-suspended")).isZero();
    }

    @Test
    void telegramStartRedirectsWithClientIdAndState() {
        ResponseEntity<Void> start = get("/auth/telegram?returnUrl=/orders");

        assertThat(start.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        URI location = start.getHeaders().getLocation();
        assertThat(location.getHost()).isEqualTo("oauth.telegram.org");
        assertThat(queryParam(location, "client_id")).isEqualTo("test-telegram-client");
        assertThat(queryParam(location, "state")).isNotBlank();
    }

    @Test
    void telegramCallbackExchangesTheCodeAndCreatesTheAccount() throws Exception {
        stubTelegramJwks();
        String idToken = telegramToken("tg-sub-new", "tg-new@example.com", telegramKey);
        when(oauthHttpClient.exchangeTelegramCode(eq("tg-code"), any())).thenReturn(idToken);

        ResponseEntity<Void> callback = telegramCallback(
                map -> map.queryParam("code", "tg-code").queryParam("state", telegramState("/orders")));

        assertThat(callback.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create(WEB_URL + "/orders"));
        cookie(callback, "khmercraft_access");
        cookie(callback, "khmercraft_refresh");

        UUID userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?", UUID.class, "tg-new@example.com");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT telegram_id FROM users WHERE id = ?", String.class, userId))
                .isEqualTo("tg-sub-new");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM oauth_accounts WHERE provider = 'TELEGRAM' AND subject = ?
                """, Integer.class, "tg-sub-new")).isEqualTo(1);
    }

    @Test
    void telegramAcceptsADirectIdTokenAndReusesTheLinkedAccount() throws Exception {
        stubTelegramJwks();
        String idToken = telegramToken("tg-sub-linked", "tg-linked@example.com", telegramKey);

        ResponseEntity<Void> first = telegramCallback(
                map -> map.queryParam("id_token", idToken).queryParam("state", telegramState("/")));
        ResponseEntity<Void> second = telegramCallback(
                map -> map.queryParam("id_token", idToken).queryParam("state", telegramState("/")));

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE telegram_id = ?", Integer.class, "tg-sub-linked"))
                .isEqualTo(1);
    }

    @Test
    void aTelegramTokenSignedByAnotherKeyIsRejected() throws Exception {
        stubTelegramJwks();
        RSAKey attackerKey = new RSAKeyGenerator(2048).keyID("tg-test-key").generate();
        String idToken = telegramToken("tg-sub-forged", "forged@example.com", attackerKey);

        ResponseEntity<Void> callback = telegramCallback(
                map -> map.queryParam("id_token", idToken).queryParam("state", telegramState("/")));

        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create("/login?oauthError=telegram"));
        assertThat(callback.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE telegram_id = ?", Integer.class, "tg-sub-forged"))
                .isZero();
    }

    @Test
    void aTelegramIdentityWithoutAnEmailCannotCreateANewAccount() throws Exception {
        stubTelegramJwks();
        String idToken = telegramToken("tg-sub-no-email", null, telegramKey);

        ResponseEntity<Void> callback = telegramCallback(
                map -> map.queryParam("id_token", idToken).queryParam("state", telegramState("/")));

        assertThat(callback.getHeaders().getLocation())
                .isEqualTo(URI.create("/login?oauthError=telegram"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE telegram_id = ?", Integer.class, "tg-sub-no-email"))
                .isZero();
    }

    private void stubGoogle(
            String code, String subject, String email, boolean verified, String name) {
        when(oauthHttpClient.exchangeGoogleCode(eq(code), any()))
                .thenReturn(new OAuthHttpClient.GoogleTokens("access-" + code, null));
        when(oauthHttpClient.googleUserInfo(eq("access-" + code), any()))
                .thenReturn(new OAuthHttpClient.GoogleUserInfo(subject, email, verified, name));
    }

    private void stubTelegramJwks() {
        when(oauthHttpClient.telegramJwks(any()))
                .thenReturn(new JWKSet(telegramKey.toPublicJWK()).toString());
    }

    private String telegramToken(String subject, String email, RSAKey key) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(TELEGRAM_ISSUER)
                .audience("test-telegram-client")
                .subject(subject)
                .claim("name", "Telegram User")
                .expirationTime(Date.from(Instant.now().plusSeconds(600)));
        if (email != null) {
            claims.claim("email", email);
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    private String googleState(String returnUrl) {
        return stateFrom("/auth/google", returnUrl);
    }

    private String telegramState(String returnUrl) {
        return stateFrom("/auth/telegram", returnUrl);
    }

    private String stateFrom(String startPath, String returnUrl) {
        String url = UriComponentsBuilder.fromUriString(baseUrl() + startPath)
                .queryParam("returnUrl", returnUrl)
                .build()
                .encode()
                .toUriString();
        ResponseEntity<Void> start = noRedirect.getForEntity(url, Void.class);
        assertThat(start.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        String state = queryParam(start.getHeaders().getLocation(), "state");
        assertThat(state).isNotBlank();
        return state;
    }

    private ResponseEntity<Void> googleCallback(String code, String state) {
        String url = UriComponentsBuilder.fromUriString(baseUrl() + "/auth/google/callback")
                .queryParam("code", code)
                .queryParam("state", state)
                .build()
                .encode()
                .toUriString();
        return noRedirect.getForEntity(url, Void.class);
    }

    private ResponseEntity<Void> telegramCallback(
            java.util.function.Consumer<UriComponentsBuilder> query) {
        UriComponentsBuilder builder =
                UriComponentsBuilder.fromUriString(baseUrl() + "/auth/telegram/callback");
        query.accept(builder);
        return noRedirect.getForEntity(builder.build().encode().toUriString(), Void.class);
    }

    private ResponseEntity<Void> get(String path) {
        return noRedirect.getForEntity(baseUrl() + path, Void.class);
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private static String queryParam(URI uri, String name) {
        return UriComponentsBuilder.fromUri(uri).build().getQueryParams().getFirst(name);
    }

    private static String cookie(ResponseEntity<Void> response, String name) {
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull();
        String prefix = name + "=";
        return cookies.stream()
                .filter(cookie -> cookie.startsWith(prefix))
                .findFirst()
                .map(cookie -> cookie.substring(prefix.length(), cookie.indexOf(';')))
                .orElseThrow(() -> new AssertionError("Missing cookie " + name));
    }

    private UUID register(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", "Secret#123");
        body.put("confirmPassword", "Secret#123");
        assertThat(http.postForEntity("/auth/register", body, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        return userId;
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }
}
