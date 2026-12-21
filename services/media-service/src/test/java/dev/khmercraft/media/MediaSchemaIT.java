package dev.khmercraft.media;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class MediaSchemaIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void mediaSchemaAndPlatformTablesExist() {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'media'
                  AND table_name IN (
                    'media_assets', 'media_variants', 'upload_sessions',
                    'outbox_events', 'idempotency_keys', 'processed_events'
                  )
                """, Integer.class);
        assertThat(count).isEqualTo(6);
    }
}
