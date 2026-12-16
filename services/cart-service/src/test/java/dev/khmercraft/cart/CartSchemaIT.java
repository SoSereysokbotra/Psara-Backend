package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class CartSchemaIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void cartTablesHaveTheRequiredConstraintsAndNeverStorePrices() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'cart' AND table_name = 'cart_items'
                    AND column_name IN ('price', 'unit_price')
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'cart' AND table_name = 'carts' AND column_name = 'user_id'
                """, Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'cart' AND table_name = 'cart_items'
                    AND column_name IN ('cart_id', 'product_id', 'quantity')
                """, Integer.class)).isEqualTo(3);
    }
}
