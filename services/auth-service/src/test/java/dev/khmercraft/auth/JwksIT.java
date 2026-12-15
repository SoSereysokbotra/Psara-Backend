package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code GET /.well-known/jwks.json} (P1-T10): public key only, and it verifies issued tokens. */
class JwksIT extends AbstractIntegrationTest {

    private static final List<String> PRIVATE_RSA_PARAMETERS = List.of("d", "p", "q", "dp", "dq", "qi", "oth");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void publishesOnlyThePublicRs256Key() throws Exception {
        ResponseEntity<String> response = http.getForEntity("/.well-known/jwks.json", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
        assertThat(response.getHeaders().getCacheControl()).contains("max-age=300").contains("public");

        JWKSet set = JWKSet.parse(response.getBody());
        assertThat(set.getKeys()).hasSize(1);
        RSAKey key = set.getKeys().get(0).toRSAKey();
        assertThat(key.isPrivate()).isFalse();
        assertThat(key.getAlgorithm().getName()).isEqualTo("RS256");
        assertThat(key.getKeyUse()).isEqualTo(KeyUse.SIGNATURE);
        assertThat(key.getKeyID()).isNotBlank();

        @SuppressWarnings("unchecked")
        Map<String, Object> raw = (Map<String, Object>) ((List<?>) JWKSet.parse(response.getBody())
                .toJSONObject(false).get("keys")).get(0);
        assertThat(raw).doesNotContainKeys(PRIVATE_RSA_PARAMETERS.toArray(String[]::new));
    }

    @Test
    void anIssuedAccessTokenVerifiesAgainstThePublishedKey() throws Exception {
        String email = "jwks-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
        Map<String, Object> register = new LinkedHashMap<>();
        register.put("name", "Sokha");
        register.put("email", email);
        register.put("password", "Secret#123");
        register.put("confirmPassword", "Secret#123");
        assertThat(http.postForEntity("/auth/register", register, Map.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        Map<String, Object> login = new LinkedHashMap<>();
        login.put("email", email);
        login.put("password", "Secret#123");
        ResponseEntity<Map> loggedIn = http.postForEntity("/auth/login", login, Map.class);
        assertThat(loggedIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        SignedJWT token = SignedJWT.parse(String.valueOf(loggedIn.getBody().get("accessToken")));

        RSAKey published = JWKSet.parse(http.getForObject("/.well-known/jwks.json", String.class))
                .getKeyByKeyId(token.getHeader().getKeyID())
                .toRSAKey();

        assertThat(published).as("published key for kid %s", token.getHeader().getKeyID()).isNotNull();
        assertThat(token.verify(new RSASSAVerifier(published))).isTrue();
    }

    @Test
    void theKeySetNeedsNoCredentialsEvenWithAGarbageToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth("not.a.jwt");

        ResponseEntity<String> response = http.exchange(
                "/.well-known/jwks.json",
                org.springframework.http.HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(headers),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
