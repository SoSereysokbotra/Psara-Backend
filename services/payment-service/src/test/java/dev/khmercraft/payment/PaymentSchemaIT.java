package dev.khmercraft.payment;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class PaymentSchemaIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void paymentSchemaSeedAndPlatformTablesExist() {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'payment'
                  AND table_name IN (
                    'payment_intents', 'payment_attempts', 'payway_transactions',
                    'refunds', 'subscription_payments', 'store_subscriptions',
                    'plan_prices', 'pos_khqr_transactions',
                    'outbox_events', 'idempotency_keys', 'processed_events'
                  )
                """, Integer.class);
        assertThat(count).isEqualTo(11);

        BigDecimal standard = jdbc.queryForObject(
                "SELECT amount FROM plan_prices WHERE plan = 'STANDARD'", BigDecimal.class);
        BigDecimal premium = jdbc.queryForObject(
                "SELECT amount FROM plan_prices WHERE plan = 'PREMIUM'", BigDecimal.class);
        assertThat(standard).isEqualByComparingTo("12.00");
        assertThat(premium).isEqualByComparingTo("29.00");
    }
}
