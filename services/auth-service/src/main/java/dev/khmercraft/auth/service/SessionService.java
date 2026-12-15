package dev.khmercraft.auth.service;

import dev.khmercraft.auth.config.JwtSigningProperties;
import dev.khmercraft.auth.domain.RefreshToken;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.repo.RefreshTokenRepository;
import dev.khmercraft.common.domain.IdGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starts an authenticated session (spec §8.1, §19.6): an RS256 access token plus an opaque refresh
 * token persisted as a SHA-256 hash. Must run inside the caller's transaction so the refresh row and
 * the state change that justified it commit together (A-6).
 */
@Service
public class SessionService {

    private static final int USER_AGENT_MAX = 255;
    private static final int IP_MAX = 45;

    private final JwtService jwtService;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtSigningProperties signingProperties;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public SessionService(
            JwtService jwtService,
            RefreshTokenRepository refreshTokenRepository,
            JwtSigningProperties signingProperties,
            IdGenerator idGenerator,
            Clock clock) {
        this.jwtService = jwtService;
        this.refreshTokenRepository = refreshTokenRepository;
        this.signingProperties = signingProperties;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Session start(User user, String userAgent, String ip) {
        JwtService.IssuedAccessToken accessToken = jwtService.issue(user);

        String refreshTokenValue = RefreshToken.newTokenValue();
        Instant refreshExpiresAt = clock.instant().plus(signingProperties.refreshTtl());
        refreshTokenRepository.save(RefreshToken.issue(
                idGenerator.nextId(),
                user.getId(),
                RefreshToken.hash(refreshTokenValue),
                refreshExpiresAt,
                truncate(userAgent, USER_AGENT_MAX),
                truncate(ip, IP_MAX)));

        return new Session(
                accessToken.value(),
                refreshTokenValue,
                signingProperties.accessTtl(),
                signingProperties.refreshTtl());
    }

    /**
     * Rotation (AUTH-7, AUTH-8): issues a new access token and a new refresh row, and marks the
     * presented row spent, linked to its replacement so a later reuse can revoke the family.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Session rotate(RefreshToken current, User user, String userAgent, String ip) {
        JwtService.IssuedAccessToken accessToken = jwtService.issue(user);

        String refreshTokenValue = RefreshToken.newTokenValue();
        Instant now = clock.instant();
        UUID replacementId = idGenerator.nextId();
        refreshTokenRepository.save(RefreshToken.issue(
                replacementId,
                user.getId(),
                RefreshToken.hash(refreshTokenValue),
                now.plus(signingProperties.refreshTtl()),
                truncate(userAgent, USER_AGENT_MAX),
                truncate(ip, IP_MAX)));
        current.rotateTo(replacementId, now);

        return new Session(
                accessToken.value(),
                refreshTokenValue,
                signingProperties.accessTtl(),
                signingProperties.refreshTtl());
    }

    private static String truncate(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** The two token values plus their lifetimes for cookie construction. */
    public record Session(
            String accessToken, String refreshToken, Duration accessTtl, Duration refreshTtl) {
    }
}
