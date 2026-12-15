package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.auth.config.SeedUsers;
import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.repo.UserRepository;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Spec §22.3 seed accounts (P1-T19): with the {@code dev} profile active the
 * {@code CommandLineRunner} seeds the four fixture accounts at startup; this IT
 * proves their state, that re-seeding is idempotent, and that a seeded account
 * can actually sign in.
 */
@ActiveProfiles({"test", "dev"})
class SeedUsersIT extends AbstractIntegrationTest {

    private static final String[][] ACCOUNTS = {
        {"admin@khmercraft.dev", "Admin#12345", "ADMIN"},
        {"seller@khmercraft.dev", "Seller#12345", "SELLER"},
        {"seller2@khmercraft.dev", "Seller#12345", "SELLER"},
        {"buyer@khmercraft.dev", "Buyer#12345", "BUYER"},
    };

    @Autowired
    private SeedUsers seedUsers;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TestRestTemplate http;

    @Test
    void seedsAllFourAccountsVerifiedActiveWithSpecPasswords() {
        for (String[] account : ACCOUNTS) {
            User user = users.findByEmailIgnoreCase(account[0]).orElseThrow();
            assertThat(user.getRole()).isEqualTo(UserRole.valueOf(account[2]));
            assertThat(user.isEmailVerified()).isTrue();
            assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
            assertThat(passwordEncoder.matches(account[1], user.getPasswordHash())).isTrue();
        }
    }

    @Test
    void seedingAgainIsIdempotentAndKeepsExistingIds() {
        Map<String, UUID> before = new LinkedHashMap<>();
        for (String[] account : ACCOUNTS) {
            before.put(account[0], users.findByEmailIgnoreCase(account[0]).orElseThrow().getId());
        }
        seedUsers.seed();
        for (String[] account : ACCOUNTS) {
            User user = users.findByEmailIgnoreCase(account[0]).orElseThrow();
            assertThat(user.getId()).isEqualTo(before.get(account[0]));
        }
        assertThat(users.findAll().stream()
                .filter(user -> user.getEmail().endsWith("@khmercraft.dev")))
                .hasSize(ACCOUNTS.length);
    }

    @Test
    void seededBuyerCanLogIn() {
        Map<String, Object> credentials = new LinkedHashMap<>();
        credentials.put("email", "buyer@khmercraft.dev");
        credentials.put("password", "Buyer#12345");
        ResponseEntity<Map> loggedIn = http.postForEntity("/auth/login", credentials, Map.class);
        assertThat(loggedIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loggedIn.getBody()).isNotNull();
        @SuppressWarnings("unchecked")
        Map<String, Object> user = (Map<String, Object>) loggedIn.getBody().get("user");
        assertThat(user).isNotNull();
        assertThat(String.valueOf(user.get("role"))).isEqualTo("BUYER");
    }
}
