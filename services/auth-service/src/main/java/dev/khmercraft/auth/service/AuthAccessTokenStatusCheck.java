package dev.khmercraft.auth.service;

import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.security.AccessTokenStatusCheck;
import dev.khmercraft.security.TokenClaims;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Live checks on every verified access token inside auth-service (P1-T10; spec §8.1 "re-read the
 * user on each request", BR-53, AUTH-9; logout denylist from P1-T7).
 *
 * <ul>
 *   <li>{@code jti} on the logout denylist → {@code REVOKED} (treated as an invalid token).</li>
 *   <li>account gone, or {@code ver} ≠ {@code users.token_version} → {@code STALE}
 *       ({@code 401 TOKEN_STALE} where a caller is required). Suspension bumps the version, so a
 *       suspended user's tokens are stale too.</li>
 * </ul>
 */
@Component
public class AuthAccessTokenStatusCheck implements AccessTokenStatusCheck {

    private static final Logger log = LoggerFactory.getLogger(AuthAccessTokenStatusCheck.class);

    private final UserRepository userRepository;
    private final AccessTokenDenylist denylist;

    public AuthAccessTokenStatusCheck(UserRepository userRepository, AccessTokenDenylist denylist) {
        this.userRepository = userRepository;
        this.denylist = denylist;
    }

    @Override
    public Status check(Jwt token) {
        if (isDenylisted(token.getId())) {
            return Status.REVOKED;
        }
        Optional<Integer> currentVersion = userRepository.findTokenVersionById(UUID.fromString(token.getSubject()));
        Object presentedVersion = token.getClaims().get(TokenClaims.TOKEN_VERSION);
        if (currentVersion.isEmpty()
                || !(presentedVersion instanceof Number number)
                || number.longValue() != currentVersion.get()) {
            return Status.STALE;
        }
        return Status.CURRENT;
    }

    private boolean isDenylisted(String tokenId) {
        try {
            return denylist.isDenied(tokenId);
        } catch (DataAccessException exception) {
            // TODO(decision): Redis unavailable while reading the denylist. Default applied: the token is
            // not treated as revoked (the ver check still runs); same exposure as Q-43. See Q-49.
            log.warn("Access-token denylist unavailable; continuing without it: {}",
                    exception.getClass().getSimpleName());
            return false;
        }
    }
}
