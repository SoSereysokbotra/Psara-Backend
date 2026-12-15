package dev.khmercraft.auth.service;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.auth.config.JwtSigningProperties;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.security.TokenClaims;
import dev.khmercraft.security.jwt.PlatformJwtProperties;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Mints RS256 access tokens with the claim contract from spec §8.1 / ADR-0004 and the platform
 * {@code AccessTokenClaimsValidator}: exact {@code iss}/{@code aud}, UUID {@code sub}, {@code role},
 * integral {@code ver}, {@code iat}/{@code exp} and a {@code jti} for the logout denylist.
 *
 * <p>The algorithm is fixed at RS256 on both sides: this service never signs with anything else.
 * Key publication (JWKS) and verification live in P1-T10; this is the signing core verify-email
 * needs to honour the §19.6 success shape.
 */
@Service
public class JwtService {

    private final RSAKey signingKey;
    private final String issuer;
    private final String audience;
    private final JwtSigningProperties signingProperties;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public JwtService(
            JwtSigningProperties signingProperties,
            PlatformJwtProperties verificationProperties,
            IdGenerator idGenerator,
            Clock clock) {
        this.signingProperties = signingProperties;
        this.issuer = verificationProperties.issuer();
        this.audience = verificationProperties.audience();
        this.signingKey = loadSigningKey(signingProperties.privateKey());
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /** Issues one access token and reports its id and expiry for the cookie and response. */
    public IssuedAccessToken issue(User user) {
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(signingProperties.accessTtl());
        UUID tokenId = idGenerator.nextId();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(user.getId().toString())
                .issuer(issuer)
                .audience(audience)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .jwtID(tokenId.toString())
                .claim(TokenClaims.ROLE, user.getRole().name())
                .claim(TokenClaims.TOKEN_VERSION, user.getTokenVersion())
                .build();
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256)
                            .keyID(signingKey.getKeyID())
                            .type(JOSEObjectType.JWT)
                            .build(),
                    claims);
            jwt.sign(new RSASSASigner(signingKey));
            return new IssuedAccessToken(jwt.serialize(), tokenId, expiresAt);
        } catch (JOSEException exception) {
            throw new IllegalStateException("Could not sign access token", exception);
        }
    }

    public RSAKey publicJwk() {
        return signingKey.toPublicJWK();
    }

    /** Parses the PEM private key and derives the public half and a stable key id. */
    private static RSAKey loadSigningKey(String pem) {
        String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            RSAPrivateKey privateKey = (RSAPrivateKey) keyFactory.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
            if (!(privateKey instanceof RSAPrivateCrtKey crtKey)) {
                throw new IllegalArgumentException("khmercraft.security.jwt.private-key must be an RSA key");
            }
            RSAPublicKey publicKey = (RSAPublicKey) keyFactory.generatePublic(
                    new RSAPublicKeySpec(crtKey.getModulus(), crtKey.getPublicExponent()));
            RSAKey jwk = new RSAKey.Builder(publicKey)
                    .privateKey(privateKey)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .build();
            return new RSAKey.Builder(jwk).keyID(jwk.computeThumbprint().toString()).build();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException | JOSEException exception) {
            throw new IllegalArgumentException(
                    "khmercraft.security.jwt.private-key must be a PEM-encoded PKCS#8 RSA key", exception);
        }
    }

    public record IssuedAccessToken(String value, UUID tokenId, Instant expiresAt) {
    }
}
