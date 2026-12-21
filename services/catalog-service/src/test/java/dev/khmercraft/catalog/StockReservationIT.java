package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class StockReservationIT extends AbstractIntegrationTest {

    private static final UUID KRAMA = UUID.fromString("018f0000-0000-7000-8000-0000000000a1");
    private static final UUID BOWL = UUID.fromString("018f0000-0000-7000-8000-0000000000a3");
    private static final UUID SILK_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000011");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void seedProducts() {
        cleanUp();
        insertProduct(KRAMA, "Silk Krama", "silk-krama", "42.00", 8, 10);
        insertProduct(BOWL, "Clay Bowl", "clay-bowl", "12.00", 2, 5);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM stock_reservations");
        jdbcTemplate.update("DELETE FROM products");
    }

    private void insertProduct(UUID id, String name, String slug, String price, int stock, int soldCount) {
        jdbcTemplate.update("""
                INSERT INTO products (id, store_id, seller_user_id, seller_name, store_name, location, name, slug,
                    description, price, category, image_url, status, stock, sold_count)
                VALUES (?, '018f0000-0000-7000-8000-000000000001', ?, 'Angkor Silk', 'Angkor Silk Studio',
                    'Siem Reap', ?, ?, 'Made by hand', ?, 'Weaving', 'https://cdn.test/full.webp', 'ACTIVE', ?, ?)
                """, id, SILK_SELLER, name, slug, new BigDecimal(price), stock, soldCount);
    }

    @Test
    @DisplayName("ORD-1 reserve decrements stock and increments sold_count atomically, idempotent per orderId")
    void reserveIsAtomicAndIdempotentPerOrderId() {
        UUID orderId = UUID.randomUUID();
        Map<String, Object> body = Map.of(
                "orderId", orderId,
                "lines", List.of(
                        Map.of("productId", KRAMA, "quantity", 3),
                        Map.of("productId", BOWL, "quantity", 1)));

        ResponseEntity<JsonNode> first = call("/internal/stock/reserve", body);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().path("lines")).hasSize(2);
        assertThat(stockOf(KRAMA)).isEqualTo(5);
        assertThat(soldOf(KRAMA)).isEqualTo(13);
        assertThat(stockOf(BOWL)).isEqualTo(1);
        assertThat(soldOf(BOWL)).isEqualTo(6);

        ResponseEntity<JsonNode> retry = call("/internal/stock/reserve", body);
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retry.getBody()).isEqualTo(first.getBody());
        assertThat(stockOf(KRAMA)).isEqualTo(5);
        assertThat(stockOf(BOWL)).isEqualTo(1);
    }

    @Test
    void insufficientStockRollsBackAllLinesAndReturnsDetails() {
        UUID orderId = UUID.randomUUID();
        Map<String, Object> body = Map.of(
                "orderId", orderId,
                "lines", List.of(
                        Map.of("productId", KRAMA, "quantity", 3),
                        Map.of("productId", BOWL, "quantity", 5)));

        ResponseEntity<JsonNode> failed = call("/internal/stock/reserve", body);
        assertThat(failed.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(failed.getBody().at("/error/code").asText()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(failed.getBody().at("/error/details/available").asInt()).isEqualTo(2);
        assertThat(failed.getBody().at("/error/details/requested").asInt()).isEqualTo(5);
        assertThat(stockOf(KRAMA)).isEqualTo(8);
        assertThat(stockOf(BOWL)).isEqualTo(2);
    }

    @Test
    @DisplayName("ORD-9 release restores stock and sold_count exactly once")
    void releaseRestoresStockExactlyOnce() {
        UUID orderId = UUID.randomUUID();
        call("/internal/stock/reserve", Map.of(
                "orderId", orderId,
                "lines", List.of(Map.of("productId", KRAMA, "quantity", 3))));
        assertThat(stockOf(KRAMA)).isEqualTo(5);
        assertThat(soldOf(KRAMA)).isEqualTo(13);

        ResponseEntity<JsonNode> released = call("/internal/stock/release", Map.of("orderId", orderId));
        assertThat(released.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(released.getBody().path("released").asBoolean()).isTrue();
        assertThat(stockOf(KRAMA)).isEqualTo(8);
        assertThat(soldOf(KRAMA)).isEqualTo(10);

        ResponseEntity<JsonNode> releasedAgain = call("/internal/stock/release", Map.of("orderId", orderId));
        assertThat(releasedAgain.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(releasedAgain.getBody().path("released").asBoolean()).isTrue();
        assertThat(stockOf(KRAMA)).isEqualTo(8);
        assertThat(soldOf(KRAMA)).isEqualTo(10);
    }

    @RepeatedTest(100)
    @DisplayName("ORD-4 concurrent reserve never oversells the last unit (100 repetitions)")
    void concurrentReserveNeverOversellsStock() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<ResponseEntity<JsonNode>> task = () -> {
                ready.countDown();
                go.await();
                return call("/internal/stock/reserve", Map.of(
                        "orderId", UUID.randomUUID(),
                        "lines", List.of(Map.of("productId", KRAMA, "quantity", 5))));
            };
            Future<ResponseEntity<JsonNode>> f1 = pool.submit(task);
            Future<ResponseEntity<JsonNode>> f2 = pool.submit(task);
            ready.await();
            go.countDown();

            ResponseEntity<JsonNode> r1 = f1.get();
            ResponseEntity<JsonNode> r2 = f2.get();
            long okCount = List.of(r1, r2).stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
            long conflictCount = List.of(r1, r2).stream()
                    .filter(r -> r.getStatusCode() == HttpStatus.CONFLICT)
                    .count();
            assertThat(okCount).isEqualTo(1);
            assertThat(conflictCount).isEqualTo(1);
            assertThat(stockOf(KRAMA)).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
    }

    private ResponseEntity<JsonNode> call(String path, Object body) {
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, serviceToken()), JsonNode.class);
    }

    private int stockOf(UUID id) {
        return jdbcTemplate.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, id);
    }

    private int soldOf(UUID id) {
        return jdbcTemplate.queryForObject("SELECT sold_count FROM products WHERE id = ?", Integer.class, id);
    }

    private static HttpHeaders serviceToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ServiceTokens.HEADER,
                new ServiceTokens("order-service", SERVICE_TOKEN_SECRET, Clock.systemUTC()).mint("catalog-service"));
        return headers;
    }
}
