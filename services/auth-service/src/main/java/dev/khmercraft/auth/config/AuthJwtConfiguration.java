package dev.khmercraft.auth.config;

import com.nimbusds.jose.JOSEException;
import dev.khmercraft.auth.service.JwtService;
import dev.khmercraft.security.jwt.PlatformJwtDecoders;
import dev.khmercraft.security.jwt.PlatformJwtProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * auth-service verifies its own access tokens with the public half of the signing key it holds
 * (P1-T10), through the platform's RS256-pinned decoder with the same {@code iss}/{@code aud} and
 * claim validators every other service uses. It therefore never fetches its own JWKS over HTTP;
 * {@code GET /.well-known/jwks.json} publishes the same key for everyone else.
 */
@Configuration
public class AuthJwtConfiguration {

    @Bean
    JwtDecoder authJwtDecoder(JwtService jwtService, PlatformJwtProperties properties) throws JOSEException {
        return PlatformJwtDecoders.fromPublicKey(
                jwtService.publicJwk().toRSAPublicKey(), properties.issuer(), properties.audience());
    }
}
