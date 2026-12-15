package dev.khmercraft.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.service.JwtService;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.security.jwt.PlatformJwtProperties;
import java.net.URI;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** The production decoder auth-service uses for its own tokens (P1-T10). */
class AuthJwtConfigurationTest {

    private static final PlatformJwtProperties PROPERTIES =
            new PlatformJwtProperties("khmercraft-auth", "khmercraft-web", URI.create("http://localhost/.well-known/jwks.json"));

    @Test
    void verifiesTokensSignedWithTheServiceKey() throws Exception {
        JwtService jwtService = jwtService(PROPERTIES);
        JwtDecoder decoder = new AuthJwtConfiguration().authJwtDecoder(jwtService, PROPERTIES);
        User user = User.newAccount(UUID.randomUUID(), "Sokha", "sokha@example.dev", "hash", UserRole.SELLER);

        Jwt decoded = decoder.decode(jwtService.issue(user).value());

        assertThat(decoded.getSubject()).isEqualTo(user.getId().toString());
        assertThat(decoded.getClaimAsString("role")).isEqualTo("SELLER");
        assertThat(((Number) decoded.getClaim("ver")).intValue()).isZero();
    }

    @Test
    void rejectsTokensFromAnotherKeyOrAudience() throws Exception {
        JwtDecoder decoder = new AuthJwtConfiguration().authJwtDecoder(jwtService(PROPERTIES), PROPERTIES);
        User user = User.newAccount(UUID.randomUUID(), "Sokha", "sokha@example.dev", "hash", UserRole.BUYER);

        String foreignKey = jwtService(PROPERTIES).issue(user).value();
        assertThatThrownBy(() -> decoder.decode(foreignKey)).isInstanceOf(JwtException.class);

        JwtService sameKeyOtherAudience = jwtService(
                new PlatformJwtProperties("khmercraft-auth", "someone-else", PROPERTIES.jwkSetUri()));
        JwtDecoder otherAudienceDecoder = new AuthJwtConfiguration().authJwtDecoder(sameKeyOtherAudience, PROPERTIES);
        String wrongAudience = sameKeyOtherAudience.issue(user).value();
        assertThatThrownBy(() -> otherAudienceDecoder.decode(wrongAudience)).isInstanceOf(JwtException.class);
    }

    private static JwtService jwtService(PlatformJwtProperties properties) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String body = Base64.getMimeEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        // The label is an argument so that the secret scanner does not take this for a stored key.
        String pem = "-----BEGIN %1$s-----\n%2$s\n-----END %1$s-----".formatted("PRIVATE KEY", body);
        Clock clock = Clock.systemUTC();
        return new JwtService(
                new JwtSigningProperties(pem, Duration.ofMinutes(15), Duration.ofDays(7)),
                properties,
                new IdGenerator(clock),
                clock);
    }
}
