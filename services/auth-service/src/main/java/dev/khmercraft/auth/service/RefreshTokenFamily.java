package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.RefreshToken;
import dev.khmercraft.auth.repo.RefreshTokenRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Revocation of one refresh-token family, shared by reuse detection (AUTH-8) and logout (spec §9
 * row 3). A family is the single-successor {@code replaced_by} chain: ancestors of a token are
 * already revoked by rotation, so revoking a token and walking forward revokes exactly its family.
 * Parallel sessions of the same user have their own chains and are untouched.
 */
@Component
public class RefreshTokenFamily {

    private final RefreshTokenRepository refreshTokenRepository;
    private final Clock clock;

    public RefreshTokenFamily(RefreshTokenRepository refreshTokenRepository, Clock clock) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.clock = clock;
    }

    /**
     * Logout: revokes the family of the presented token value, if the value names a stored token.
     * Unknown or already-revoked values are not an error, so repeating the call is harmless.
     *
     * @return whether the value named a stored token
     */
    @Transactional
    public boolean revokePresented(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) {
            return false;
        }
        return refreshTokenRepository.findForUpdateByTokenHash(RefreshToken.hash(presentedToken))
                .map(token -> {
                    revokeFrom(token, clock.instant());
                    return true;
                })
                .orElse(false);
    }

    /**
     * Revokes {@code token} (a no-op if it is already revoked) and every descendant, each locked
     * while it is changed. Must join the caller's transaction so the whole family commits at once.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeFrom(RefreshToken token, Instant now) {
        token.revoke(now);
        UUID next = token.getReplacedBy();
        while (next != null) {
            RefreshToken successor = refreshTokenRepository.findForUpdateById(next).orElse(null);
            if (successor == null) {
                return;
            }
            successor.revoke(now);
            next = successor.getReplacedBy();
        }
    }
}
