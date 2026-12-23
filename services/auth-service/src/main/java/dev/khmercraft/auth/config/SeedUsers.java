package dev.khmercraft.auth.config;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.common.domain.IdGenerator;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spec §22.3 seed accounts: local dev fixtures only, never production credentials.
 * The {@code dev} profile gate keeps this bean out of every other environment, and
 * seeding is idempotent — an existing account (matched case-insensitively by
 * email, BR-50) is left untouched, so re-running never duplicates or resets data.
 * All four accounts are seeded verified and {@code ACTIVE}: login rejects
 * unverified accounts, so a seed that could not sign in would be useless.
 * Passwords are the §22.3 literals, hashed with the platform BCrypt(12) encoder
 * at seed time; hashes and passwords are never logged (A-16/A-17).
 * Stores, products and categories from §22.3 belong to their owning services
 * and arrive with their phases (A-4/A-5); orders stay empty by spec.
 */
@Component
@Profile("dev")
public class SeedUsers implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedUsers.class);

    /** Display names are not specified in §22.3; these fixture defaults are local-dev only. */
    private record SeedAccount(UUID fixedId, String name, String email, String password, UserRole role) {
    }

    private static final SeedAccount[] ACCOUNTS = {
        new SeedAccount(null, "Platform Admin", "admin@khmercraft.dev", "Admin#12345", UserRole.ADMIN),
        new SeedAccount(UUID.fromString("018f0000-0000-7000-8000-000000000011"),
                "Angkor Silk Seller", "seller@khmercraft.dev", "Seller#12345", UserRole.SELLER),
        new SeedAccount(UUID.fromString("018f0000-0000-7000-8000-000000000012"),
                "Kampot Pottery Seller", "seller2@khmercraft.dev", "Seller#12345", UserRole.SELLER),
        new SeedAccount(null, "Demo Buyer", "buyer@khmercraft.dev", "Buyer#12345", UserRole.BUYER),
    };

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final IdGenerator idGenerator;

    public SeedUsers(UserRepository users, PasswordEncoder passwordEncoder, IdGenerator idGenerator) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.idGenerator = idGenerator;
    }

    @Override
    public void run(String... args) {
        seed();
    }

    /** Inserts any missing §22.3 account; safe to call repeatedly and concurrently per email. */
    @Transactional
    public void seed() {
        for (SeedAccount account : ACCOUNTS) {
            if (users.findByEmailIgnoreCase(account.email()).isPresent()) {
                log.info("Seed user {} already present, skipping", account.email());
                continue;
            }
            UUID id = account.fixedId() != null ? account.fixedId() : idGenerator.nextId();
            User user = User.newAccount(id, account.name(), account.email(),
                    passwordEncoder.encode(account.password()), account.role());
            user.markEmailVerified();
            users.save(user);
            log.info("Seeded user {} with role {}", account.email(), account.role());
        }
    }
}
