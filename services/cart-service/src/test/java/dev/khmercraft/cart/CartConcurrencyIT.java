package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class CartConcurrencyIT extends CartIntegrationTest {

    @BeforeEach
    void reset() {
        clearCarts();
    }

    @Test
    void simultaneousAddsCreateOneLineWithoutExceedingStock() {
        List<CompletableFuture<ResponseEntity<JsonNode>>> requests = IntStream.range(0, 12)
                .mapToObj(index -> CompletableFuture.supplyAsync(
                        () -> postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1))))
                .toList();
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).join();

        List<ResponseEntity<JsonNode>> responses = requests.stream().map(CompletableFuture::join).toList();
        long accepted = responses.stream().filter(response -> response.getStatusCode() == HttpStatus.OK).count();
        long rejected = responses.stream().filter(response -> response.getStatusCode() == HttpStatus.CONFLICT).count();
        assertThat(accepted).isEqualTo(8);
        assertThat(rejected).isEqualTo(4);
        assertThat(accepted + rejected).isEqualTo(responses.size());

        JsonNode cart = getAs(USER_A, "/api/cart").getBody();
        assertThat(cart.path("items")).hasSize(1);
        assertThat(cart.at("/items/0/quantity").asInt()).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM carts WHERE user_id = ?", Integer.class, USER_A))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cart_items", Integer.class)).isEqualTo(1);
    }
}
