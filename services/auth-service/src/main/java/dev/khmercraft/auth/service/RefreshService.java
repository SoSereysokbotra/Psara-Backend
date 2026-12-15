package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.RefreshToken;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.RefreshTokenRepository;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refresh rotation with reuse detection (spec §19.6, AUTH-7, AUTH-8).
 *
 * <p>The presented cookie is looked up under a pessimistic write lock, so one of two concurrent
 * refreshes wins and the other observes the committed revocation. A valid, unexpired token for an
 * active account is rotated; an already-revoked token is reuse, and every descendant of that token
 * is revoked before the request fails with {@code 401 INVALID_REFRESH_TOKEN}. Revocations commit
 * even though the request fails, hence {@code noRollbackFor}.
 */
@Service
public class RefreshService {

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final RefreshTokenFamily refreshTokenFamily;
    private final Clock clock;

    public RefreshService(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            SessionService sessionService,
            RefreshTokenFamily refreshTokenFamily,
            Clock clock) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
        this.sessionService = sessionService;
        this.refreshTokenFamily = refreshTokenFamily;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = PlatformException.class)
    public Refreshed refresh(String presentedToken, String userAgent, String ip) {
        if (presentedToken == null || presentedToken.isBlank()) {
            throw invalidRefreshToken();
        }

        Optional<RefreshToken> found =
                refreshTokenRepository.findForUpdateByTokenHash(RefreshToken.hash(presentedToken));
        if (found.isEmpty()) {
            throw invalidRefreshToken();
        }

        Instant now = clock.instant();
        RefreshToken current = found.get();
        if (current.isRevoked()) {
            refreshTokenFamily.revokeFrom(current, now);
            throw invalidRefreshToken();
        }
        if (current.isExpired(now)) {
            throw invalidRefreshToken();
        }

        User user = userRepository.findById(current.getUserId()).orElseThrow(RefreshService::invalidRefreshToken);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw invalidRefreshToken();
        }

        SessionService.Session session = sessionService.rotate(current, user, userAgent, ip);
        return new Refreshed(user, session);
    }

    private static PlatformException invalidRefreshToken() {
        return new PlatformException(ErrorCode.INVALID_REFRESH_TOKEN, "Invalid refresh token");
    }

    public record Refreshed(User user, SessionService.Session session) {
    }
}
