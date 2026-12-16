package dev.khmercraft.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ServiceTokensTest {

    private static final String SECRET = "unit-test-secret-with-enough-bytes-0001";
    private static final Instant NOW = Instant.parse("2026-12-16T08:00:00Z");

    private final ServiceTokens store = tokens("store-service", SECRET, NOW);
    private final ServiceTokens catalog = tokens("catalog-service", SECRET, NOW);

    private static ServiceTokens tokens(String name, String secret, Instant now) {
        return new ServiceTokens(name, secret, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void theCalledServiceLearnsWhoCalls() {
        assertThat(catalog.verify(store.mint("catalog-service"))).contains("store-service");
    }

    @Test
    void aTokenForAnotherServiceIsRefused() {
        assertThat(catalog.verify(store.mint("auth-service"))).isEmpty();
    }

    @Test
    void aTokenSignedWithAnotherSecretIsRefused() {
        ServiceTokens stranger = tokens("store-service", "another-secret-with-enough-bytes-000002", NOW);
        assertThat(catalog.verify(stranger.mint("catalog-service"))).isEmpty();
    }

    @Test
    void aTokenLivesOneMinutePlusThirtySecondsOfClockDifference() {
        String token = store.mint("catalog-service");
        assertThat(tokens("catalog-service", SECRET, NOW.plusSeconds(89)).verify(token)).isPresent();
        assertThat(tokens("catalog-service", SECRET, NOW.plusSeconds(90)).verify(token)).isEmpty();
    }

    @Test
    void aTokenWithoutAnExpiryOrWithoutASignatureIsRefused() throws Exception {
        JWTClaimsSet endless = new JWTClaimsSet.Builder().issuer("store-service").audience("catalog-service").build();
        SignedJWT signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), endless);
        signed.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        assertThat(catalog.verify(signed.serialize())).isEmpty();

        JWTClaimsSet unsigned = new JWTClaimsSet.Builder(endless)
                .expirationTime(java.util.Date.from(NOW.plus(Duration.ofMinutes(1)))).build();
        assertThat(catalog.verify(new PlainJWT(unsigned).serialize())).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not-a-token", "a.b.c"})
    void anythingElseIsRefused(String token) {
        assertThat(catalog.verify(token)).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "thirty-one-bytes-is-one-missing"})
    void aWeakSecretFailsStartup(String secret) {
        assertThatThrownBy(() -> tokens("store-service", secret, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("khmercraft.security.service-token.secret");
    }

    @Test
    void aMissingServiceNameFailsStartup() {
        assertThatThrownBy(() -> tokens(" ", SECRET, NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("spring.application.name");
    }
}
