package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CartResponseContractIT extends CartIntegrationTest {

    private static final UUID CART =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-000000000101");
    private static final UUID LINE =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-000000000103");

    @Autowired
    private dev.khmercraft.cart.service.CartCache cache;

    @BeforeEach
    void canonicalCart() {
        clearCarts();
        jdbc.update("INSERT INTO carts (id, user_id, created_at, updated_at) VALUES (?, ?, ?, ?)",
                CART, USER_A, Timestamp.from(Instant.parse("2026-12-01T10:00:00Z")),
                Timestamp.from(Instant.parse("2026-12-02T10:00:00Z")));
        jdbc.update("INSERT INTO cart_items (id, cart_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                LINE, CART, CONTRACT_PRODUCT);
        cache.invalidate(USER_A);
    }

    @Test
    void theResponseMatchesTheCommittedCartShapeFixture() {
        JsonNode response = getAs(USER_A, "/api/cart").getBody();

        assertThat(response).isEqualTo(contract("cart/cart-response.json"));
    }
}
