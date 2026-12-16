package dev.khmercraft.store.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The two stores of §22.3, for the {@code dev} profile only. Safe to run again. The ids are the ones
 * that the catalog seed gives to the products of these stores and to their sellers.
 */
@Component
@Profile("dev")
public class StoreSeed implements CommandLineRunner {

    private final JdbcTemplate jdbc;

    public StoreSeed(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The paid plan gets an end date, because a plan without one reads as STARTER (BR-31). */
    @Override
    public void run(String... args) {
        jdbc.update("""
                INSERT INTO stores (id, user_id, store_name, slug, category, location, theme, subscription_plan,
                    plan_expires_at, onboarding_status, verification_status, verified_at)
                VALUES
                    ('018f0000-0000-7000-8000-000000000001', '018f0000-0000-7000-8000-000000000011',
                     'Angkor Silk Studio', 'angkor-silk-studio', 'Weaving', 'Siem Reap', 'FOREST', 'PREMIUM',
                     now() + INTERVAL '1 year', 'COMPLETED', 'VERIFIED', now()),
                    ('018f0000-0000-7000-8000-000000000002', '018f0000-0000-7000-8000-000000000012',
                     'Kampot Pottery', 'kampot-pottery', 'Pottery', 'Kampot', 'CLAY', 'STARTER',
                     NULL, 'COMPLETED', 'VERIFIED', now())
                ON CONFLICT DO NOTHING
                """);
    }
}
