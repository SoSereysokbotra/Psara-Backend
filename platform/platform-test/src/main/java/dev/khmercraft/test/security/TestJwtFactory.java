package dev.khmercraft.test.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.security.TokenClaims;
import dev.khmercraft.test.fixture.TestUserFixture;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Objects;
import java.util.UUID;

/** Mints short-lived RS256 access tokens with the claims required by the platform security contract. */
public final class TestJwtFactory {

    public static final String ISSUER = "khmercraft-auth-test";
    public static final String AUDIENCE = "khmercraft-web-test";
    private static final IdGenerator IDS = new IdGenerator();
    private static final RSAKey SIGNING_KEY = generateSigningKey();

    private TestJwtFactory() {}

    public static String token(TestUserFixture user) {
        Objects.requireNonNull(user, "user must not be null");
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(user.id().toString())
                .claim(TokenClaims.ROLE, user.role().name())
                .claim(TokenClaims.TOKEN_VERSION, user.tokenVersion())
                .issuer(ISSUER)
                .audience(AUDIENCE)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(issuedAt.plus(15, ChronoUnit.MINUTES)))
                .jwtID(IDS.nextId().toString())
                .build();
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256)
                            .keyID(SIGNING_KEY.getKeyID())
                            .type(JOSEObjectType.JWT)
                            .build(),
                    claims);
            jwt.sign(new RSASSASigner(SIGNING_KEY));
            return jwt.serialize();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not mint test access token", exception);
        }
    }

    /** Public JWK for test resource-server configuration; the private key is never exposed. */
    public static RSAKey publicJwk() {
        return SIGNING_KEY.toPublicJWK();
    }

    /**
     * The fixture private key as a PEM PKCS#8 document, for services that sign tokens (auth-service).
     * It is generated in memory per JVM and never used outside tests.
     */
    public static String privateKeyPem() {
        try {
            String base64 = java.util.Base64.getMimeEncoder(64, "\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                    .encodeToString(SIGNING_KEY.toRSAPrivateKey().getEncoded());
            return "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----";
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not export in-memory test signing key", exception);
        }
    }

    private static RSAKey generateSigningKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not generate in-memory test signing key", exception);
        }
    }
}
