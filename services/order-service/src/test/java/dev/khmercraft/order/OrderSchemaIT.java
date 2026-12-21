package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class OrderSchemaIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void orderSchemaAndPlatformTablesExist() {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'order'
                  AND table_name IN (
                    'orders', 'order_items', 'delivery_info', 'order_status_history',
                    'order_sagas', 'outbox_events', 'idempotency_keys', 'processed_events'
                  )
                """, Integer.class);
        assertThat(count).isEqualTo(8);
    }
}
