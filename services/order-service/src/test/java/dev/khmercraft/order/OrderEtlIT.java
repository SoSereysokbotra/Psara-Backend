package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.order.domain.OrderChannel;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.PaymentMethod;
import dev.khmercraft.order.domain.PaymentStatus;
import dev.khmercraft.order.migration.LegacyOrderImporter;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class OrderEtlIT extends AbstractIntegrationTest {

    @Autowired
    private LegacyOrderImporter legacyImporter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanBefore() {
        cleanDatabase();
    }

    @AfterEach
    void cleanAfter() {
        cleanDatabase();
    }

    private void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM order_status_history");
        jdbcTemplate.update("DELETE FROM delivery_info");
        jdbcTemplate.update("DELETE FROM order_items");
        jdbcTemplate.update("DELETE FROM orders");
    }

    @Test
    @DisplayName("Historical order ETL reconciles count and money totals exactly without re-pricing")
    void etlReconcilesCountAndMoneyTotalsExactly() {
        LegacyOrderImporter.LegacyOrderRecord first = record(
                "65f000000000000000000001", "KC-260101-LEGACY1", "25.00", "3.50", "28.50",
                new BigDecimal("25.00"), 1);
        LegacyOrderImporter.LegacyOrderRecord second = record(
                "65f000000000000000000011", "KC-260102-LEGACY2", "12.34", "0.00", "12.34",
                new BigDecimal("6.17"), 2);

        UUID idFirst = legacyImporter.importOrder(first);
        UUID idSecond = legacyImporter.importOrder(second);
        assertThat(legacyImporter.importOrder(first)).isEqualTo(idFirst);
        assertThat(legacyImporter.importOrder(second)).isEqualTo(idSecond);

        BigDecimal sourceSubtotal = first.subtotal().add(second.subtotal());
        BigDecimal sourceDelivery = first.deliveryFee().add(second.deliveryFee());
        BigDecimal sourceTotal = first.totalAmount().add(second.totalAmount());

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders", Integer.class)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM order_items", Integer.class)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT sum(subtotal) FROM orders", BigDecimal.class))
                .isEqualByComparingTo(sourceSubtotal);
        assertThat(jdbcTemplate.queryForObject("SELECT sum(delivery_fee) FROM orders", BigDecimal.class))
                .isEqualByComparingTo(sourceDelivery);
        assertThat(jdbcTemplate.queryForObject("SELECT sum(total_amount) FROM orders", BigDecimal.class))
                .isEqualByComparingTo(sourceTotal);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT unit_price FROM order_items WHERE order_id = ?", BigDecimal.class, idSecond))
                .isEqualByComparingTo("6.17");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT subtotal FROM order_items WHERE order_id = ?", BigDecimal.class, idSecond))
                .isEqualByComparingTo("12.34");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT product_name FROM order_items WHERE order_id = ?", String.class, idSecond))
                .isEqualTo("Legacy Krama");
    }

    private static LegacyOrderImporter.LegacyOrderRecord record(
            String legacyId,
            String orderNumber,
            String subtotal,
            String deliveryFee,
            String total,
            BigDecimal unitPrice,
            int quantity) {
        return new LegacyOrderImporter.LegacyOrderRecord(
                legacyId,
                orderNumber,
                "65f000000000000000000002",
                "Legacy Buyer",
                "+85512000111",
                PaymentMethod.COD,
                PaymentStatus.PAID,
                OrderStatus.DELIVERED,
                new BigDecimal(subtotal),
                new BigDecimal(deliveryFee),
                new BigDecimal(total),
                OrderChannel.MARKETPLACE,
                List.of(new LegacyOrderImporter.LegacyItem(
                        "65f000000000000000000003",
                        "Legacy Krama",
                        null,
                        "65f000000000000000000004",
                        "65f000000000000000000005",
                        "Legacy Seller",
                        "Legacy Store",
                        unitPrice,
                        quantity)),
                new LegacyOrderImporter.LegacyDelivery(
                        "Legacy Buyer", "+85512000111", "Phnom Penh", "Phnom Penh", "St 1", null),
                Instant.parse("2026-01-01T10:00:00Z"),
                Instant.parse("2026-01-02T10:00:00Z"));
    }
}
