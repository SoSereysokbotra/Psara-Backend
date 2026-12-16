package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.cart.service.CartCache;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "resilience4j.circuitbreaker.instances.cart-catalog.wait-duration-in-open-state=10s")
class CartReadWriteIT extends CartIntegrationTest {

    @Autowired
    private CircuitBreakerRegistry circuitBreakers;

    @Autowired
    private CartCache cache;

    @BeforeEach
    void reset() {
        clearCarts();
        circuitBreakers.circuitBreaker("cart-catalog").reset();
    }

    @Test
    void cartOneThroughThreeUseCurrentServerPricesAndTheFlatFee() {
        JsonNode empty = getAs(USER_A, "/api/cart").getBody();
        assertThat(empty.path("items")).isEmpty();
        assertThat(empty.path("subtotal").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(empty.path("deliveryFee").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(empty.path("total").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(empty.path("itemCount").asInt()).isZero();

        JsonNode first = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1)).getBody();
        JsonNode merged = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1)).getBody();
        assertThat(merged.path("items")).hasSize(1);
        assertThat(merged.at("/items/0/quantity").asInt()).isEqualTo(2);
        assertThat(merged.at("/items/0/price").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(merged.path("subtotal").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(merged.path("deliveryFee").decimalValue()).isEqualByComparingTo("3.50");
        assertThat(merged.path("total").decimalValue()).isEqualByComparingTo("43.50");
        assertThat(first.path("items")).hasSize(1);

        JsonNode free = postAs(USER_B, "/api/cart/items",
                Map.of("productId", FREE_DELIVERY_PRODUCT, "quantity", 2)).getBody();
        assertThat(free.path("subtotal").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(free.path("deliveryFee").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(free.path("total").decimalValue()).isEqualByComparingTo("50.00");
    }

    @Test
    void addAndUpdateQuantitiesValidateAgainstMergedStock() {
        var overStockOnFirstAdd = postAs(USER_B, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 9));
        assertThat(overStockOnFirstAdd.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(overStockOnFirstAdd)).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(overStockOnFirstAdd.getBody().at("/error/details/available").asInt()).isEqualTo(8);
        assertThat(overStockOnFirstAdd.getBody().at("/error/details/requested").asInt()).isEqualTo(9);

        postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 2));
        var overStock = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 7));
        assertThat(overStock.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(overStock)).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(overStock.getBody().at("/error/details/available").asInt()).isEqualTo(8);
        assertThat(overStock.getBody().at("/error/details/requested").asInt()).isEqualTo(9);

        JsonNode cart = getAs(USER_A, "/api/cart").getBody();
        String itemId = cart.at("/items/0/id").asText();
        var updateOverStock = patchAs(USER_A, "/api/cart/items/" + itemId, Map.of("quantity", 9));
        assertThat(updateOverStock.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(updateOverStock)).isEqualTo("INSUFFICIENT_STOCK");
    }

    @Test
    void draftsAndArchivedProductsAreNotReturnedAndPriceIsRefetched() {
        postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 2));
        JsonNode cart = getAs(USER_A, "/api/cart").getBody();
        UUID itemId = UUID.fromString(cart.at("/items/0/id").asText());
        UUID cartId = UUID.fromString(cart.path("id").asText());
        jdbc.update("INSERT INTO cart_items (id, cart_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), cartId, DRAFT_PRODUCT);
        jdbc.update("INSERT INTO cart_items (id, cart_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                UUID.randomUUID(), cartId, ARCHIVED_PRODUCT);
        cache.invalidate(USER_A);
        var refs = jdbc.queryForList(
                "SELECT product_id FROM cart_items WHERE cart_id = ?", UUID.class, cartId);
        assertThat(refs).hasSize(3);

        CartIntegrationTest.PRODUCTS.put(PRODUCT,
                product(PRODUCT, "Silk Krama", "silk-krama", "25.00", 8, "ACTIVE"));
        JsonNode updated = getAs(USER_A, "/api/cart").getBody();
        assertThat(updated.path("items")).hasSize(1);
        assertThat(updated.at("/items/0/id").asText()).isEqualTo(itemId.toString());
        assertThat(updated.at("/items/0/price").decimalValue()).isEqualByComparingTo("25.00");
        assertThat(updated.path("subtotal").decimalValue()).isEqualByComparingTo("50.00");
        assertThat(updated.path("itemCount").asInt()).isEqualTo(2);
        assertThat(BATCH_SIZES).contains(3);
    }

    @Test
    void largeCartEnrichmentIsSplitIntoCatalogBatchesOfAtMostOneHundred() {
        UUID cartId = UUID.randomUUID();
        jdbc.update("INSERT INTO carts (id, user_id, created_at, updated_at) VALUES (?, ?, ?, ?)",
                cartId, USER_A, Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        for (int index = 0; index < 101; index++) {
            UUID productId = UUID.randomUUID();
            PRODUCTS.put(productId,
                    product(productId, "Product " + index, "product-" + index, "1.00", 8, "ACTIVE"));
            jdbc.update("INSERT INTO cart_items (id, cart_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                    UUID.randomUUID(), cartId, productId);
        }

        JsonNode cart = getAs(USER_A, "/api/cart").getBody();

        assertThat(cart.path("items")).hasSize(101);
        assertThat(BATCH_SIZES).containsExactly(100, 1);
    }

    @Test
    void catalogOutageAndOpenBreakerReturnUnknownLinesWithoutPrices() {
        postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 2));
        BATCH_SIZES.clear();
        catalogStatus = 503;

        for (int attempt = 0; attempt < 5; attempt++) {
            var degraded = getAs(USER_A, "/api/cart");
            assertThat(degraded.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertUnknown(degraded.getBody(), 2);
        }
        int callsAtOpen = BATCH_SIZES.size();
        var breakerOpen = getAs(USER_A, "/api/cart");
        assertThat(breakerOpen.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertUnknown(breakerOpen.getBody(), 2);
        assertThat(BATCH_SIZES).hasSize(callsAtOpen);
    }

    @Test
    void catalogTimeoutAlsoReturnsAValidDegradedCart() throws InterruptedException {
        postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1));
        catalogDelayMillis = 2200;
        CountDownLatch responseComplete = new CountDownLatch(1);
        catalogResponseComplete = responseComplete;

        var response = getAs(USER_A, "/api/cart");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertUnknown(response.getBody(), 1);
        assertThat(responseComplete.await(3, TimeUnit.SECONDS)).isTrue();
        catalogResponseComplete = null;
    }

    @Test
    void zeroAndThousandQuantitiesAreValidationErrors() {
        var addZero = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 0));
        var addThousand = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1000));
        var updateZero = patchAs(USER_A, "/api/cart/items/" + UUID.randomUUID(), Map.of("quantity", 0));
        var updateThousand = patchAs(USER_A, "/api/cart/items/" + UUID.randomUUID(), Map.of("quantity", 1000));
        for (var response : List.of(addZero, addThousand, updateZero, updateThousand)) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(code(response)).isEqualTo("VALIDATION_ERROR");
        }
    }

    @Test
    void clientCannotSupplyCartOwnerOrPriceFields() {
        var spoofed = postAs(USER_A, "/api/cart/items",
                Map.of("productId", PRODUCT, "quantity", 1, "userId", USER_B, "price", "0.01"));

        assertThat(spoofed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(code(spoofed)).isEqualTo("VALIDATION_ERROR");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM carts WHERE user_id = ?", Integer.class, USER_A))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM carts WHERE user_id = ?", Integer.class, USER_B))
                .isZero();
    }

    @Test
    void versionedCartUsesStringMoneyAndProblemDetails() {
        JsonNode response = postAs(USER_A, "/api/v1/cart/items",
                Map.of("productId", PRODUCT, "quantity", 2)).getBody();
        assertThat(response.at("/items/0/price/amount").asText()).isEqualTo("20.00");
        assertThat(response.at("/items/0/price/currency").asText()).isEqualTo("USD");
        assertThat(response.at("/subtotal/amount").asText()).isEqualTo("40.00");
        assertThat(response.at("/deliveryFee/amount").asText()).isEqualTo("3.50");
        assertThat(response.at("/total/amount").asText()).isEqualTo("43.50");

        var invalid = postAs(USER_A, "/api/v1/cart/items",
                Map.of("productId", PRODUCT, "quantity", 1000));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(invalid.getBody().path("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(invalid.getBody().path("status").asInt()).isEqualTo(422);

        catalogStatus = 503;
        JsonNode degraded = getAs(USER_A, "/api/v1/cart").getBody();
        assertThat(degraded.at("/items/0/status").asText()).isEqualTo("UNKNOWN");
        assertThat(degraded.at("/items/0/price").isNull()).isTrue();
        assertThat(degraded.path("subtotal").isNull()).isTrue();

        catalogStatus = 200;
        String itemId = response.at("/items/0/id").asText();
        JsonNode updated = patchAs(USER_A, "/api/v1/cart/items/" + itemId, Map.of("quantity", 3)).getBody();
        assertThat(updated.at("/items/0/quantity").asInt()).isEqualTo(3);
        assertThat(deleteAs(USER_A, "/api/v1/cart/items/" + itemId).getBody().path("items")).isEmpty();
        assertThat(deleteAs(USER_A, "/api/v1/cart/clear").getBody().path("items")).isEmpty();
    }

    @Test
    void foreignItemsAre404AndClearIsIdempotent() {
        JsonNode ownCart = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1)).getBody();
        String itemId = ownCart.at("/items/0/id").asText();
        var foreignUpdate = patchAs(USER_B, "/api/cart/items/" + itemId, Map.of("quantity", 2));
        var foreignDelete = deleteAs(USER_B, "/api/cart/items/" + itemId);
        assertThat(foreignUpdate.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(foreignUpdate)).isEqualTo("CART_ITEM_NOT_FOUND");
        assertThat(foreignDelete.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(foreignDelete)).isEqualTo("CART_ITEM_NOT_FOUND");

        JsonNode cleared = deleteAs(USER_A, "/api/cart/clear").getBody();
        assertThat(cleared.path("items")).isEmpty();
        assertThat(cleared.path("itemCount").asInt()).isZero();
        assertThat(deleteAs(USER_A, "/api/cart/clear").getBody().path("items")).isEmpty();
        var foreignClear = deleteAs(USER_B, "/api/cart/clear");
        assertThat(foreignClear.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void deletingTheLastLineReturnsAnEmptyCartAndMissingProductIsNotFound() {
        var missingProduct = postAs(USER_A, "/api/cart/items",
                Map.of("productId", UUID.randomUUID(), "quantity", 1));
        assertThat(missingProduct.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(missingProduct)).isEqualTo("PRODUCT_NOT_FOUND");

        JsonNode cart = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1)).getBody();
        var removed = deleteAs(USER_A, "/api/cart/items/" + cart.at("/items/0/id").asText());
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(removed.getBody().path("items")).isEmpty();
        assertThat(removed.getBody().path("subtotal").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
        var missingItem = deleteAs(USER_A, "/api/cart/items/" + UUID.randomUUID());
        assertThat(missingItem.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(missingItem)).isEqualTo("CART_ITEM_NOT_FOUND");
    }

    @Test
    void updatingALineWhoseProductWasDeletedReturnsProductNotFound() {
        JsonNode cart = postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1)).getBody();
        UUID itemId = UUID.fromString(cart.at("/items/0/id").asText());
        PRODUCTS.remove(PRODUCT);

        var response = patchAs(USER_A, "/api/cart/items/" + itemId, Map.of("quantity", 2));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(response)).isEqualTo("PRODUCT_NOT_FOUND");
    }

    private static void assertUnknown(JsonNode cart, int expectedItemCount) {
        assertThat(cart.path("items")).hasSize(1);
        assertThat(cart.at("/items/0/status").asText()).isEqualTo("UNKNOWN");
        assertThat(cart.at("/items/0/productId").asText()).isEqualTo(PRODUCT.toString());
        assertThat(cart.at("/items/0/price").isNull()).isTrue();
        assertThat(cart.at("/items/0/subtotal").isNull()).isTrue();
        assertThat(cart.path("subtotal").isNull()).isTrue();
        assertThat(cart.path("deliveryFee").isNull()).isTrue();
        assertThat(cart.path("total").isNull()).isTrue();
        assertThat(cart.path("itemCount").asInt()).isEqualTo(expectedItemCount);
    }
}
