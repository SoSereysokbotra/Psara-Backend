package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.CurrentUsers;
import dev.khmercraft.security.jwt.PlatformJwtDecoders;
import dev.khmercraft.security.jwt.PlatformJwtProperties;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.security.TestJwtFactory;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Token bridge (P1-T18): an independently configured consumer validates a token
 * minted by this service using only the published JWKS document, through the
 * production consumer decoder. The test configuration deliberately points its
 * JWKS URI at a dead address and verifies in-process, so this IT builds its own
 * decoder against the live server port — the legacy-stack/gateway contract.
 */
class TokenBridgeIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${local.server.port}")
    private int port;

    private record Issued(String accessToken, String userId, String role) {
    }

    private JwtDecoder legacyDecoder() {
        return PlatformJwtDecoders.fromJwkSetUri(new PlatformJwtProperties(
                TestJwtFactory.ISSUER, TestJwtFactory.AUDIENCE,
                URI.create("http://127.0.0.1:" + port + "/.well-known/jwks.json")));
    }

    private Issued login() {
        String email = "bridge-" + UUID.randomUUID() + "@example.dev";
        Map<String, Object> register = new LinkedHashMap<>();
        register.put("name", "Sokha");
        register.put("email", email);
        register.put("password", "Secret#123");
        register.put("confirmPassword", "Secret#123");
        ResponseEntity<Map> registered = http.postForEntity("/auth/register", register, Map.class);
        assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        Map<String, Object> credentials = new LinkedHashMap<>();
        credentials.put("email", email);
        credentials.put("password", "Secret#123");
        ResponseEntity<Map> loggedIn = http.postForEntity("/auth/login", credentials, Map.class);
        assertThat(loggedIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = loggedIn.getBody();
        assertThat(body).isNotNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> user = (Map<String, Object>) body.get("user");
        assertThat(user).isNotNull();
        return new Issued(String.valueOf(body.get("accessToken")),
                String.valueOf(user.get("id")), String.valueOf(user.get("role")));
    }

    @Test
    void tokenMintedByAuthServiceVerifiesAgainstPublishedJwks() {
        Issued issued = login();
        Jwt jwt = legacyDecoder().decode(issued.accessToken());
        CurrentUser currentUser = CurrentUsers.fromJwt(jwt);
        assertThat(currentUser.id()).isEqualTo(UUID.fromString(issued.userId()));
        assertThat(currentUser.role()).isEqualTo(issued.role());
        assertThat(currentUser.tokenVersion()).isGreaterThanOrEqualTo(0);
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(TestJwtFactory.ISSUER);
        assertThat(jwt.getAudience()).contains(TestJwtFactory.AUDIENCE);
        assertThat(jwt.getExpiresAt()).isAfter(jwt.getIssuedAt());
    }

    @Test
    void tokenSignedWithForeignKeyUnderSameKidIsRejected() throws Exception {
        Issued issued = login();
        SignedJWT original = SignedJWT.parse(issued.accessToken());
        String kid = original.getHeader().getKeyID();
        RSAKey foreignKey = new RSAKeyGenerator(2048).keyID(kid).generate();
        SignedJWT forged = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).type(JOSEObjectType.JWT).build(),
                original.getJWTClaimsSet());
        forged.sign(new RSASSASigner(foreignKey));
        assertThatThrownBy(() -> legacyDecoder().decode(forged.serialize()))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void tokenWithUnknownKidIsRejected() throws Exception {
        Issued issued = login();
        SignedJWT original = SignedJWT.parse(issued.accessToken());
        RSAKey foreignKey = new RSAKeyGenerator(2048)
                .keyID("unknown-kid-" + UUID.randomUUID()).generate();
        SignedJWT forged = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID(foreignKey.getKeyID()).type(JOSEObjectType.JWT).build(),
                original.getJWTClaimsSet());
        forged.sign(new RSASSASigner(foreignKey));
        assertThatThrownBy(() -> legacyDecoder().decode(forged.serialize()))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void tamperedPayloadIsRejected() throws Exception {
        Issued issued = login();
        SignedJWT original = SignedJWT.parse(issued.accessToken());
        JWTClaimsSet escalated = new JWTClaimsSet.Builder(original.getJWTClaimsSet())
                .claim("role", "ADMIN").build();
        String[] parts = issued.accessToken().split("\\.");
        String escalatedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(escalated.toJSONObject().toString().getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + escalatedPayload + "." + parts[2];
        assertThatThrownBy(() -> legacyDecoder().decode(tampered))
                .isInstanceOf(JwtException.class);
    }
}
