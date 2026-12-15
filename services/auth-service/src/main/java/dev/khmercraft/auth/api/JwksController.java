package dev.khmercraft.auth.api;

import com.nimbusds.jose.jwk.JWKSet;
import dev.khmercraft.auth.service.JwtService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /.well-known/jwks.json} (spec §8.1 "RS256 + JWKS", §12 resource-server config,
 * ADR-0004): the public signing key every other service and the gateway use to verify access tokens.
 * Public and unauthenticated; only public key parameters are ever serialised.
 */
@RestController
@SecurityRequirements
@Tag(name = "Infrastructure", description = "Verification keys and service metadata.")
public class JwksController {

    /** Verifiers cache the set; five minutes keeps a key rotation visible quickly. */
    private static final Duration CACHE_FOR = Duration.ofMinutes(5);

    private final JwtService jwtService;

    public JwksController(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Operation(
            summary = "Publish the access-token signing key",
            description = "Public. The RS256 public key as a JWK set (kid = RFC 7638 thumbprint, no "
                    + "private parameters) with Cache-Control: public, max-age=300. Verifiers pin "
                    + "RS256, select by kid and refetch on an unknown kid (SECURITY_ARCHITECTURE "
                    + "§13).")
    @GetMapping("/.well-known/jwks.json")
    public ResponseEntity<Map<String, Object>> jwks() {
        Map<String, Object> body = new JWKSet(jwtService.publicJwk()).toJSONObject(true);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(CACHE_FOR).cachePublic())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
