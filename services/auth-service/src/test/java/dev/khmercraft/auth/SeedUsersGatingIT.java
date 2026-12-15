package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.auth.config.SeedUsers;
import dev.khmercraft.test.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Spec §22.3 seed accounts (P1-T19) are dev fixtures only: in the {@code test}
 * profile (no {@code dev}) the seeder bean must not exist, so fixtures can never
 * reach a non-dev environment by accident.
 */
class SeedUsersGatingIT extends AbstractIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void seedUsersBeanIsAbsentOutsideDevProfile() {
        assertThat(context.getBeansOfType(SeedUsers.class)).isEmpty();
    }
}
