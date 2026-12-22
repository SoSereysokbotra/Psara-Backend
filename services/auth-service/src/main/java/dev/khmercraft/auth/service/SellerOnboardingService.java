package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The account half of opening a store (§9 row 40, P7-T11, BUG-043). store-service asks before it creates the store:
 * the account must be active and its email verified, as the legacy {@code createStore} required, and when the
 * onboarding includes a plan or a payment method a BUYER becomes a SELLER and gets a new session, because the token
 * that made the request still says BUYER. Asking again changes nothing: an account that is already a SELLER keeps
 * its session.
 */
// TODO(decision): Q-126 — the internal route and its checks reproduce the legacy createStore; §20.17 does not list it.
@Service
public class SellerOnboardingService {

    /** {@code session} is set only when the role changed. */
    public record Outcome(boolean roleChanged, SessionService.Session session) {
    }

    private final UserRepository users;
    private final SessionService sessions;

    public SellerOnboardingService(UserRepository users, SessionService sessions) {
        this.users = users;
        this.sessions = sessions;
    }

    @Transactional
    public Outcome complete(UUID userId, boolean promoteToSeller, String userAgent, String ip) {
        // Locked: two concurrent store creations must not both start a session for one promotion.
        User user = users.findForUpdateById(userId)
                .orElseThrow(() -> new PlatformException(ErrorCode.USER_NOT_FOUND, "User not found"));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new PlatformException(ErrorCode.ACCOUNT_INACTIVE, "This account is not active.");
        }
        if (!user.isEmailVerified()) {
            throw new PlatformException(ErrorCode.EMAIL_NOT_VERIFIED, "Verify your email before creating a store.");
        }
        if (!promoteToSeller || user.getRole() != UserRole.BUYER) {
            return new Outcome(false, null);
        }
        user.upgradeToSeller();
        return new Outcome(true, sessions.start(user, userAgent, ip));
    }
}
