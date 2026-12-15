package dev.khmercraft.auth.service;

import dev.khmercraft.auth.domain.PasswordHistoryEntry;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.repo.PasswordHistoryRepository;
import dev.khmercraft.common.domain.IdGenerator;
import java.time.Instant;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The password reuse rule (spec §9 row 38, SECURITY_ARCHITECTURE §4; storage decided in Q-47): a new
 * password may not equal the current one or any of the {@value #REMEMBERED} previous passwords. The
 * history keeps exactly that many previous hashes per user; older rows are deleted.
 */
@Component
public class PasswordReusePolicy {

    /** How many previous passwords are remembered, besides the current one. */
    public static final int REMEMBERED = 3;

    private final PasswordHistoryRepository historyRepository;
    private final PasswordEncoder passwordEncoder;
    private final IdGenerator idGenerator;

    public PasswordReusePolicy(
            PasswordHistoryRepository historyRepository, PasswordEncoder passwordEncoder, IdGenerator idGenerator) {
        this.historyRepository = historyRepository;
        this.passwordEncoder = passwordEncoder;
        this.idGenerator = idGenerator;
    }

    /** Whether {@code rawPassword} is the user's current password or one of the remembered ones. */
    public boolean isRecentlyUsed(User user, String rawPassword) {
        if (passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            return true;
        }
        List<PasswordHistoryEntry> previous = historyRepository.findTop3ByUserIdOrderByCreatedAtDescIdDesc(user.getId());
        return previous.stream().anyMatch(entry -> passwordEncoder.matches(rawPassword, entry.getPasswordHash()));
    }

    /**
     * Records the hash being replaced and trims the history to {@value #REMEMBERED} rows. Call it
     * before the user's hash is overwritten, in the same transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void rememberOutgoing(User user, Instant at) {
        historyRepository.save(PasswordHistoryEntry.of(idGenerator.nextId(), user.getId(), user.getPasswordHash(), at));
        historyRepository.deleteAllButNewest(user.getId(), REMEMBERED);
    }
}
