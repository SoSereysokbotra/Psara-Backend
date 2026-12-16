package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.cart.service.CartCache;
import dev.khmercraft.security.ServiceTokens;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class InternalCartIT extends CartIntegrationTest {

    private static final UUID FIXTURE_CART =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-000000000101");
    private static final UUID FIXTURE_LINE =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-000000000103");
    private static final ServiceTokens ORDER_SIDE =
            new ServiceTokens("order-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());

    @Autowired
    private CartCache cache;

    @BeforeEach
    void reset() {
        clearCarts();
    }

    @Test
    void internalGetAndClearRequireAServiceTokenAndAreIdempotent() {
        postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 2));
        String path = "/internal/carts/" + USER_A;

        assertThat(get(path).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(getAs(USER_A, path).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<JsonNode> internal = callInternal(HttpMethod.GET, path);
        assertThat(internal.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(internal.getBody().at("/items/0/quantity").asInt()).isEqualTo(2);

        assertThat(callInternal(HttpMethod.DELETE, path).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(callInternal(HttpMethod.DELETE, path).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(getAs(USER_A, "/api/cart").getBody().path("items")).isEmpty();
    }

    @Test
    void internalGetForAnUnknownUserReturnsAnEmptyCart() {
        UUID user = UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000c9");
        ResponseEntity<JsonNode> response = callInternal(HttpMethod.GET, "/internal/carts/" + user);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("userId").asText()).isEqualTo(user.toString());
        assertThat(response.getBody().path("items")).isEmpty();
    }

    @Test
    void internalCartPayloadMatchesTheSharedCartShapeFixture() {
        jdbc.update("INSERT INTO carts (id, user_id, created_at, updated_at) VALUES (?, ?, ?, ?)",
                FIXTURE_CART, USER_A, Timestamp.from(Instant.parse("2026-12-01T10:00:00Z")),
                Timestamp.from(Instant.parse("2026-12-02T10:00:00Z")));
        jdbc.update("INSERT INTO cart_items (id, cart_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                FIXTURE_LINE, FIXTURE_CART, CONTRACT_PRODUCT);
        cache.invalidate(USER_A);

        assertThat(callInternal(HttpMethod.GET, "/internal/carts/" + USER_A).getBody())
                .isEqualTo(contract("cart/cart-response.json"));
    }

    private ResponseEntity<JsonNode> callInternal(HttpMethod method, String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ServiceTokens.HEADER, ORDER_SIDE.mint("cart-service"));
        return http.exchange(path, method, new HttpEntity<>(headers), JsonNode.class);
    }
}
