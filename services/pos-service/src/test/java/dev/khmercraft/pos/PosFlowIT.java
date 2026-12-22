package dev.khmercraft.pos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.pos.service.PosEvents;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * P11 end to end with store-, catalog- and payment-service stubbed: registers, shifts, cash and KHQR sales,
 * refunds, voids, reports (POS-1…POS-11), the dev-only simulation, and a full shop day that reconciles to the
 * cent. The stub catalog keeps stock like catalog-service does: reserve and release, idempotent per sale id.
 */
@ActiveProfiles("dev")
class PosFlowIT extends AbstractIntegrationTest {

    private static final UUID SELLER_A = UUID.fromString("018f0000-0000-7000-8000-000000000c11");
    private static final UUID SELLER_B = UUID.fromString("018f0000-0000-7000-8000-000000000c12");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000000ca1");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000000cb1");
    private static final UUID SILK = UUID.fromString("018f0000-0000-7000-8000-000000000d01");
    private static final UUID POT = UUID.fromString("018f0000-0000-7000-8000-000000000d02");
    private static final UUID SCARF = UUID.fromString("018f0000-0000-7000-8000-000000000d03");
    private static final UUID BASKET = UUID.fromString("018f0000-0000-7000-8000-000000000d04");
    /** Friday 25 December 2026, 10:00 in Phnom Penh. */
    private static final Instant MORNING = Instant.parse("2026-12-25T03:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final MutableClock CLOCK = new MutableClock();
    private static final Map<UUID, ObjectNode> PRODUCTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> STOCK = new ConcurrentHashMap<>();
    private static final Map<String, ArrayNode> RESERVED = new ConcurrentHashMap<>();
    private static final Set<String> RELEASED = ConcurrentHashMap.newKeySet();
    private static final Map<String, ObjectNode> KHQR = new ConcurrentHashMap<>();
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.setExecutor(Executors.newCachedThreadPool());
            stubServer.createContext("/internal/stores/", PosFlowIT::store);
            stubServer.createContext("/internal/products/batch", PosFlowIT::products);
            stubServer.createContext("/internal/stock/reserve", PosFlowIT::reserve);
            stubServer.createContext("/internal/stock/release", PosFlowIT::release);
            stubServer.createContext("/internal/payments/pos-khqr", PosFlowIT::payment);
            stubServer.start();
        }
        String base = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        registry.add("khmercraft.pos.store-service-uri", () -> base);
        registry.add("khmercraft.pos.catalog-service-uri", () -> base);
        registry.add("khmercraft.pos.payment-service-uri", () -> base);
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @TestConfiguration
    static class ClockConfiguration {
        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private RestClient client;

    @BeforeEach
    void setUp() {
        CLOCK.set(MORNING);
        PRODUCTS.clear();
        STOCK.clear();
        RESERVED.clear();
        RELEASED.clear();
        KHQR.clear();
        product(SILK, STORE_A, "Silk Krama", "12.50", 100);
        product(POT, STORE_A, "Clay Pot", "8.00", 100);
        product(SCARF, STORE_A, "Lotus Scarf", "7.25", 100);
        product(BASKET, STORE_B, "Rattan Basket", "5.00", 100);
        for (String table : List.of("pos_refund_lines", "pos_refunds", "pos_order_lines", "pos_orders", "pos_cash_movements",
                "pos_shifts", "pos_registers", "pos_khqr_settings", "outbox_events", "processed_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    // ------------------------------------------------------------------ registers

    @Test
    @DisplayName("POS-10, POS-11: registers are provisioned, numbered, unique per store and store-scoped")
    void registers() {
        ResponseEntity<JsonNode> listed = get(a("/registers"), SELLER_A);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody()).hasSize(1);
        JsonNode main = listed.getBody().get(0);
        assertThat(main.path("name").asText()).isEqualTo("Main Register");
        assertThat(main.path("registerNumber").asText()).isEqualTo("REG-01");
        assertThat(main.path("location").asText()).isEqualTo("Front Counter");
        assertThat(main.at("/settings/receiptHeader").asText()).isEqualTo("Welcome to Angkor Silk Studio!");
        assertThat(get(a("/registers"), SELLER_A).getBody()).as("provisioned once").hasSize(1);

        ResponseEntity<JsonNode> second = post(v1("/registers"), SELLER_A, Map.of("name", "Market Stall"));
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getBody().path("registerNumber").asText()).isEqualTo("REG-02");
        assertThat(second.getBody().path("status").asText()).isEqualTo("ACTIVE");

        ResponseEntity<JsonNode> duplicate = post(a("/registers"), SELLER_A, Map.of("name", "Again", "registerNumber", "REG-02"));
        assertThat(duplicate.getStatusCode()).as("POS-10").isEqualTo(HttpStatus.CONFLICT);
        assertThat(code(duplicate)).isEqualTo("REGISTER_NUMBER_TAKEN");
        assertThat(post(a("/registers"), SELLER_A, Map.of("registerNumber", "REG-09")).getStatusCode())
                .as("name is required").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        String id = second.getBody().path("id").asText();
        ResponseEntity<JsonNode> patched = patch(a("/registers/" + id), SELLER_A, Map.of("status", "MAINTENANCE",
                "settings", Map.of("defaultTaxRate", 10, "receiptFooter", "Arkun!", "unknown", "dropped")));
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().path("status").asText()).isEqualTo("MAINTENANCE");
        assertThat(patched.getBody().path("name").asText()).isEqualTo("Market Stall");
        assertThat(patched.getBody().at("/settings/defaultTaxRate").asInt()).isEqualTo(10);
        assertThat(patched.getBody().at("/settings/receiptFooter").asText()).isEqualTo("Arkun!");
        assertThat(patched.getBody().path("settings").has("unknown")).isFalse();
        assertThat(patch(a("/registers/" + id), SELLER_A, Map.of("status", "BROKEN")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(patch(a("/registers/" + id), SELLER_A, Map.of("settings", Map.of("defaultTaxRate", 101))).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // POS-11: another store's register, and another seller's store, are not found.
        String foreign = get(b("/registers"), SELLER_B).getBody().get(0).path("id").asText();
        ResponseEntity<JsonNode> crossRegister = patch(a("/registers/" + foreign), SELLER_A, Map.of("name", "Mine now"));
        assertThat(crossRegister.getStatusCode()).as("POS-11").isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(a("/registers"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(code(get(a("/registers"), SELLER_B))).isEqualTo("STORE_NOT_FOUND");
        assertThat(post(a("/registers"), SELLER_B, Map.of("name", "Sneaky")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ------------------------------------------------------------------ shifts and the drawer

    @Test
    @DisplayName("POS-1, POS-2, POS-7: one open shift per register, cash movements, adjustment and variance")
    void shiftLifecycle() {
        JsonNode none = get(a("/shift"), SELLER_A).getBody();
        assertThat(none == null || none.isNull()).as("no open shift is JSON null (legacy)").isTrue();
        assertThat(post(a("/shift/open"), SELLER_A, Map.of("startingCash", -1)).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> opened = post(a("/shift/open"), SELLER_A, Map.of("startingCash", 100, "notes", "Morning"));
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode shift = opened.getBody();
        assertThat(shift.path("status").asText()).isEqualTo("OPEN");
        assertThat(shift.path("registerName").asText()).isEqualTo("Main Register");
        assertThat(shift.path("cashierName").asText()).isEqualTo("Angkor Silk Studio");
        assertMoney(shift, "startingCash", "100.00");
        assertMoney(shift, "expectedCash", "100.00");
        assertMoney(shift, "cashIn", "0.00");
        assertThat(shift.path("cashMovements")).hasSize(1);
        assertThat(shift.at("/cashMovements/0/reason").asText()).isEqualTo("Opening float");

        ResponseEntity<JsonNode> twice = post(a("/shift/open"), SELLER_A, Map.of("startingCash", 50));
        assertThat(twice.getStatusCode()).as("POS-1").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(code(twice)).isEqualTo("SHIFT_ALREADY_OPEN");
        assertThat(count("SELECT count(*) FROM pos_shifts WHERE status = 'OPEN'")).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO pos_shifts (id, store_id, seller_user_id, register_id, cashier_id, cashier_name, status)
                SELECT gen_random_uuid(), store_id, seller_user_id, register_id, cashier_id, cashier_name, 'OPEN' FROM pos_shifts
                """)).as("ux_open_shift_register").isInstanceOf(DataIntegrityViolationException.class);

        assertThat(post(a("/shift/cash-movement"), SELLER_A, Map.of("type", "SIDEWAYS", "amount", 5)).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> zero = post(a("/shift/cash-movement"), SELLER_A, Map.of("type", "IN", "amount", 0));
        assertThat(zero.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(code(zero)).isEqualTo("INVALID_AMOUNT");

        JsonNode out = post(a("/shift/cash-movement"), SELLER_A, Map.of("type", "OUT", "amount", 12.5, "reason", "Ice")).getBody();
        assertMoney(out, "expectedCash", "87.50");
        assertMoney(out, "cashOut", "12.50");
        JsonNode in = post(a("/shift/cash-movement"), SELLER_A, Map.of("type", "IN", "amount", 20)).getBody();
        assertMoney(in, "expectedCash", "107.50");
        assertThat(in.at("/cashMovements/2/reason").asText()).isEqualTo("Cash IN");
        JsonNode adjusted = post(a("/shift/cash-movement"), SELLER_A, Map.of("type", "ADJUSTMENT", "amount", 2.5)).getBody();
        assertMoney(adjusted, "expectedCash", "110.00");

        assertThat(post(a("/shift/close"), SELLER_A, Map.of()).getStatusCode()).as("actualCash is required")
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> closed = post(a("/shift/close"), SELLER_A, Map.of("actualCash", 108, "notes", "Short"));
        assertThat(closed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(closed.getBody().path("status").asText()).isEqualTo("CLOSED");
        assertMoney(closed.getBody(), "actualCash", "108.00");
        assertMoney(closed.getBody(), "variance", "-2.00");
        assertThat(closed.getBody().path("notes").asText()).isEqualTo("Morning | Short");
        assertThat(eventTypes()).containsExactly(PosEvents.SHIFT_CLOSED);

        ResponseEntity<JsonNode> again = post(a("/shift/close"), SELLER_A, Map.of("actualCash", 108));
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 10));
        JsonNode over = post(v1("/shift/close"), SELLER_A, Map.of("actualCash", 10.75)).getBody();
        assertThat(over.at("/variance/amount").asText()).as("positive variance, v1 money").isEqualTo("0.75");
        assertThat(over.at("/variance/currency").asText()).isEqualTo("USD");

        JsonNode page = get(a("/shifts?limit=1"), SELLER_A).getBody();
        assertThat(page.path("total").asInt()).isEqualTo(2);
        assertThat(page.path("totalPages").asInt()).isEqualTo(2);
        assertThat(page.path("shifts")).hasSize(1);
        assertThat(get(a("/shifts"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(a("/shift"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post(a("/shift/open"), SELLER_B, Map.of()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post(a("/shift/close"), SELLER_B, Map.of("actualCash", 1)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post(a("/shift/cash-movement"), SELLER_B, Map.of("type", "IN", "amount", 1)).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("P11-T11: two cashiers closing the same shift at once close it once")
    void concurrentCloseClosesOnce() throws Exception {
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 40));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ResponseEntity<JsonNode>>> closes = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                closes.add(pool.submit(() -> {
                    start.await();
                    return post(a("/shift/close"), SELLER_A, Map.of("actualCash", 40));
                }));
            }
            start.countDown();
            List<HttpStatus> statuses = new ArrayList<>();
            for (Future<ResponseEntity<JsonNode>> close : closes) {
                statuses.add(HttpStatus.valueOf(close.get().getStatusCode().value()));
            }
            assertThat(statuses).containsOnlyOnce(HttpStatus.OK);
            // The loser either waited on the row lock (409) or arrived after the commit and found no open shift (404).
            assertThat(statuses).filteredOn(status -> status != HttpStatus.OK)
                    .singleElement().isIn(HttpStatus.CONFLICT, HttpStatus.NOT_FOUND);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'pos.shift.closed.v1'")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ cash sales

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("POS-3, POS-8: a cash sale is priced by catalog, takes stock and gives change; refusals change nothing")
    void cashSales() {
        ResponseEntity<JsonNode> noShift = post(a("/orders"), SELLER_A, sale("POS_CASH", SILK, 1));
        assertThat(noShift.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 20));

        Map<String, Object> body = sale("CASH", SILK, 2, POT, 1);
        body.put("cashReceived", 40);
        body.put("discountAmount", 1);
        body.put("taxAmount", 0.5);
        body.put("customerName", "Sokha");
        ((List<Map<String, Object>>) body.get("items")).get(0).put("price", 0.01);
        ResponseEntity<JsonNode> sold = post(a("/orders"), SELLER_A, body);
        assertThat(sold.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode order = sold.getBody().path("order");
        assertThat(order.path("orderNumber").asText()).as("BR-07").matches("^KC-POS-261225-[0-9A-Z]{6}$");
        assertThat(order.path("paymentStatus").asText()).isEqualTo("PAID");
        assertMoney(order, "totalAmount", "32.50");
        JsonNode receipt = sold.getBody().path("receipt");
        assertMoney(receipt, "subtotal", "33.00");
        assertMoney(receipt, "cashReceived", "40.00");
        assertMoney(receipt, "change", "7.50");
        assertThat(receipt.path("paymentMethod").asText()).isEqualTo("CASH");
        assertThat(receipt.path("customerName").asText()).isEqualTo("Sokha");
        assertThat(receipt.path("items")).hasSize(2);
        assertThat(sold.getBody().has("khqr")).isFalse();
        assertThat(STOCK.get(SILK)).as("POS-3").isEqualTo(98);
        assertThat(STOCK.get(POT)).isEqualTo(99);
        JsonNode shift = currentShift();
        assertMoney(shift, "cashSales", "32.50");
        assertMoney(shift, "expectedCash", "52.50");
        assertThat(shift.path("orderIds")).hasSize(1);

        Map<String, Object> exact = sale("POS_CASH", SCARF, 1);
        assertMoney(post(a("/orders"), SELLER_A, exact).getBody().path("receipt"), "change", "0.00");

        // Refusals leave stock and the drawer as they were (POS-8).
        JsonNode before = currentShift();
        Map<String, Object> under = sale("POS_CASH", SILK, 1);
        under.put("cashReceived", 10);
        assertRefused(post(a("/orders"), SELLER_A, under), HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        ResponseEntity<JsonNode> tooMany = post(a("/orders"), SELLER_A, sale("POS_CASH", SILK, 99));
        assertRefused(tooMany, HttpStatus.CONFLICT, "INSUFFICIENT_STOCK");
        assertThat(tooMany.getBody().at("/error/details/available").asInt()).isEqualTo(98);
        assertThat(tooMany.getBody().at("/error/details/requested").asInt()).isEqualTo(99);
        assertRefused(post(a("/orders"), SELLER_A, sale("POS_CASH", BASKET, 1)), HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND");
        PRODUCTS.get(POT).put("status", "ARCHIVED");
        ResponseEntity<JsonNode> archived = post(a("/orders"), SELLER_A, sale("POS_CASH", POT, 1));
        assertRefused(archived, HttpStatus.CONFLICT, "PRODUCT_UNAVAILABLE");
        assertThat(archived.getBody().at("/error/message").asText()).contains("Clay Pot");
        assertRefused(post(a("/orders"), SELLER_A, Map.of("items", List.of(), "paymentMethod", "POS_CASH")),
                HttpStatus.BAD_REQUEST, "CART_EMPTY");
        assertRefused(post(a("/orders"), SELLER_A, sale("CARD", SILK, 1)), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(post(a("/orders"), SELLER_A, sale("POS_CASH", SILK, 0)), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(post(a("/orders"), SELLER_B, sale("POS_CASH", SILK, 1)), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        JsonNode after = currentShift();
        assertThat(after.path("expectedCash")).isEqualTo(before.path("expectedCash"));
        assertThat(after.path("totalSales")).isEqualTo(before.path("totalSales"));
        assertThat(STOCK.get(SILK)).isEqualTo(98);
        assertThat(count("SELECT count(*) FROM pos_orders")).isEqualTo(2);
        assertThat(RELEASED).as("nothing was reserved for a refused sale").isEmpty();

        // The order list, legacy and v1.
        JsonNode list = get(a("/orders?search=sokha"), SELLER_A).getBody();
        assertThat(list.path("total").asInt()).isEqualTo(1);
        JsonNode row = list.at("/orders/0");
        assertThat(row.path("total").asText()).isEqualTo("$32.50");
        assertThat(row.path("orderStatus").asText()).isEqualTo("DELIVERED");
        assertThat(row.path("refundStatus").asText()).isEqualTo("NONE");
        assertThat(row.path("isVoided").asBoolean()).isFalse();
        assertThat(row.path("items")).hasSize(2);
        JsonNode v1Row = get(v1("/orders?status=DELIVERED"), SELLER_A).getBody().at("/orders/0");
        assertThat(v1Row.has("total")).isFalse();
        assertThat(v1Row.at("/totalAmount/currency").asText()).isEqualTo("USD");
        assertThat(get(a("/orders?status=LOST"), SELLER_A).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(get(a("/orders?status=PENDING"), SELLER_A).getBody().path("total").asInt()).isZero();
        assertThat(get(a("/orders"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ------------------------------------------------------------------ KHQR

    @Test
    @DisplayName("POS-4, POS-12 (dev): a KHQR sale waits for its payment and only then takes stock")
    void khqrSales() {
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 0));
        JsonNode unset = get(a("/khqr/settings"), SELLER_A).getBody();
        assertThat(unset.path("configured").asBoolean()).isFalse();
        assertThat(unset.path("merchantName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(unset.path("paywayAvailable").asBoolean()).isFalse();
        assertRefused(post(a("/khqr/generate"), SELLER_A, Map.of("amount", 5)), HttpStatus.CONFLICT, "KHQR_NOT_SET_UP");
        assertRefused(post(a("/orders"), SELLER_A, sale("POS_KHQR", SILK, 1)), HttpStatus.CONFLICT, "KHQR_NOT_SET_UP");

        assertThat(put(a("/khqr/settings"), SELLER_A, Map.of("bakongAccountId", "not an account", "merchantName", "Angkor"))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(put(a("/khqr/settings"), SELLER_A, Map.of("bakongAccountId", "angkor@aba", "merchantName", "x".repeat(26)))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        JsonNode set = put(v1("/khqr/settings"), SELLER_A,
                Map.of("bakongAccountId", "Angkor.Silk@ABA", "merchantName", "Angkor Silk", "city", "Siem Reap")).getBody();
        assertThat(set.path("bakongAccountId").asText()).isEqualTo("angkor.silk@aba");
        assertThat(set.path("configured").asBoolean()).isTrue();

        ResponseEntity<JsonNode> pending = post(a("/orders"), SELLER_A, sale("KHQR", SILK, 2));
        assertThat(pending.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode order = pending.getBody().path("order");
        assertThat(order.path("paymentStatus").asText()).isEqualTo("PENDING");
        JsonNode qr = pending.getBody().path("khqr");
        String tranId = qr.path("tranId").asText();
        assertThat(order.path("khqrTranId").asText()).isEqualTo(tranId);
        assertThat(tranId).matches("^KC-POS-.*");
        assertMoney(qr, "amount", "25.00");
        assertThat(qr.path("qrString").asText()).startsWith("000201010212").contains("angkor.silk@aba").contains("6009Siem Reap");
        assertThat(qr.path("payTo").asText()).isEqualTo("angkor.silk@aba");
        assertThat(pending.getBody().toString()).as("A-15").doesNotContain("base64").doesNotContain("qrImage");
        assertThat(STOCK.get(SILK)).as("POS-4: stock untouched until paid").isEqualTo(100);
        assertMoney(currentShift(), "khqrSales", "0.00");
        assertThat(eventTypes()).isEmpty();
        assertThat(get(a("/orders?status=PENDING"), SELLER_A).getBody().at("/orders/0/orderStatus").asText()).isEqualTo("PENDING");

        JsonNode checked = get(a("/khqr/check/" + tranId), SELLER_A).getBody();
        assertThat(checked.path("status").asText()).isEqualTo("PENDING");
        assertThat(checked.path("paid").asBoolean()).isFalse();
        assertThat(checked.path("manual").asBoolean()).isTrue();
        assertThat(get(a("/khqr/check/" + tranId), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(b("/khqr/check/" + tranId), SELLER_B).getStatusCode()).as("another store's KHQR").isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(a("/khqr/check/KC-POS-000000-NOPE00"), SELLER_A).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post(a("/khqr/simulate/" + tranId), SELLER_B, Map.of()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        JsonNode simulated = post(a("/khqr/simulate/" + tranId), SELLER_A, Map.of()).getBody();
        assertThat(simulated.path("paid").asBoolean()).isTrue();
        assertThat(simulated.path("simulated").asBoolean()).isTrue();
        assertThat(STOCK.get(SILK)).isEqualTo(98);
        JsonNode shift = currentShift();
        assertMoney(shift, "khqrSales", "25.00");
        assertMoney(shift, "expectedCash", "0.00");
        assertThat(eventTypes()).containsExactly(PosEvents.SALE_COMPLETED);
        JsonNode paidCheck = get(v1("/khqr/check/" + tranId), SELLER_A).getBody();
        assertThat(paidCheck.path("paid").asBoolean()).isTrue();
        assertThat(paidCheck.path("manual").asBoolean()).isFalse();
        assertThat(eventTypes()).as("a second check completes nothing twice").hasSize(1);
        assertThat(STOCK.get(SILK)).isEqualTo(98);

        // A Bakong KHQR shown first, then rung up: the cashier ringing it up confirms the transfer (Q-103).
        JsonNode generated = post(v1("/khqr/generate"), SELLER_A, Map.of("amount", 8)).getBody();
        assertThat(generated.at("/amount/amount").asText()).isEqualTo("8.00");
        String shown = generated.path("tranId").asText();
        Map<String, Object> mismatch = sale("POS_KHQR", SILK, 1);
        mismatch.put("paymentTranId", shown);
        assertRefused(post(a("/orders"), SELLER_A, mismatch), HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        Map<String, Object> linked = sale("POS_KHQR", POT, 1);
        linked.put("paymentTranId", shown);
        JsonNode linkedSale = post(a("/orders"), SELLER_A, linked).getBody();
        assertThat(linkedSale.at("/order/paymentStatus").asText()).isEqualTo("PAID");
        assertThat(KHQR.get(shown).path("confirmedBy").asText()).isEqualTo("MANUAL");
        JsonNode replay = post(a("/orders"), SELLER_A, linked).getBody();
        assertThat(replay.at("/order/id").asText()).as("the same KHQR rings up one sale").isEqualTo(linkedSale.at("/order/id").asText());
        assertThat(STOCK.get(POT)).isEqualTo(99);
        assertMoney(currentShift(), "khqrSales", "33.00");

        assertRefused(post(a("/khqr/generate"), SELLER_A, Map.of("amount", 0)), HttpStatus.BAD_REQUEST, "INVALID_AMOUNT");
        assertThat(post(a("/khqr/generate"), SELLER_B, Map.of("amount", 1)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get(a("/khqr/settings"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(put(a("/khqr/settings"), SELLER_B, Map.of("merchantName", "x")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // An empty account removes it (legacy).
        assertThat(put(a("/khqr/settings"), SELLER_A, Map.of("bakongAccountId", "", "merchantName", "Angkor Silk")).getBody()
                .path("configured").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("A paid KHQR whose goods sold out meanwhile leaves the sale pending; an expired one cannot be rung up")
    void khqrEdgeCases() {
        post(a("/shift/open"), SELLER_A, Map.of());
        put(a("/khqr/settings"), SELLER_A, Map.of("bakongAccountId", "angkor@aba", "merchantName", "Angkor"));
        JsonNode pending = post(a("/orders"), SELLER_A, sale("POS_KHQR", SCARF, 2)).getBody();
        String tranId = pending.at("/khqr/tranId").asText();
        STOCK.put(SCARF, 1);
        post(a("/khqr/simulate/" + tranId), SELLER_A, Map.of());
        assertThat(get(a("/orders?status=PENDING"), SELLER_A).getBody().path("total").asInt()).isEqualTo(1);
        assertThat(STOCK.get(SCARF)).isEqualTo(1);
        assertThat(eventTypes()).isEmpty();

        // The cashier voids it; an unpaid sale returns no stock because it took none.
        JsonNode voided = post(a("/orders/" + pending.at("/order/id").asText() + "/void"), SELLER_A, null).getBody();
        assertThat(voided.path("isVoided").asBoolean()).isTrue();
        assertThat(voided.path("voidReason").asText()).isEqualTo("Manager Void");
        assertThat(STOCK.get(SCARF)).isEqualTo(1);
        assertThat(currentShift().path("voidsCount").asInt()).isEqualTo(1);

        String expired = post(a("/khqr/generate"), SELLER_A, Map.of("amount", 12.5)).getBody().path("tranId").asText();
        KHQR.get(expired).put("status", "EXPIRED");
        Map<String, Object> late = sale("POS_KHQR", SILK, 1);
        late.put("paymentTranId", expired);
        assertRefused(post(a("/orders"), SELLER_A, late), HttpStatus.CONFLICT, "KHQR_EXPIRED");
        Map<String, Object> unknown = sale("POS_KHQR", SILK, 1);
        unknown.put("paymentTranId", "KC-POS-000000-NOPE00");
        assertRefused(post(a("/orders"), SELLER_A, unknown), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    // ------------------------------------------------------------------ refunds and voids

    @Test
    @DisplayName("POS-5, POS-6: refunds are partial, proportional and once per sale; voids restore stock and totals")
    void refundsAndVoids() {
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 50));
        Map<String, Object> discounted = sale("POS_CASH", SILK, 2, POT, 1);
        discounted.put("discountAmount", 3);
        JsonNode sold = post(a("/orders"), SELLER_A, discounted).getBody();
        String saleId = sold.at("/order/id").asText();
        assertMoney(sold.path("order"), "totalAmount", "30.00");

        assertRefused(post(a("/orders/" + saleId + "/refund"), SELLER_A, Map.of("items", List.of(item(SILK, 1)))),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(post(a("/orders/" + saleId + "/refund"), SELLER_A, refund("Wrong size", item(SCARF, 1))),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(post(a("/orders/" + saleId + "/refund"), SELLER_A, refund("Too many", item(SILK, 3))),
                HttpStatus.BAD_REQUEST, "REFUND_LIMIT_EXCEEDED");
        assertRefused(post(a("/orders/" + saleId + "/refund"), SELLER_B, refund("x", item(SILK, 1))),
                HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");

        Map<String, Object> partial = refund("Wrong colour", item(SILK, 1));
        partial.put("refundAmount", 999);
        ResponseEntity<JsonNode> refunded = post(a("/orders/" + saleId + "/refund"), SELLER_A, partial);
        assertThat(refunded.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode refund = refunded.getBody();
        assertThat(refund.path("refundNumber").asText()).matches("^KC-RF-261225-[0-9A-Z]{6}$");
        assertMoney(refund, "totalRefundAmount", "11.36");
        assertThat(refund.path("refundMethod").asText()).isEqualTo("CASH");
        assertThat(refund.at("/items/0/returnToInventory").asBoolean()).isTrue();
        JsonNode shift = currentShift();
        assertMoney(shift, "refundsTotal", "11.36");
        assertMoney(shift, "expectedCash", "68.64");
        assertThat(shift.path("returnsCount").asInt()).isEqualTo(1);
        assertThat(STOCK.get(SILK)).as("restocking is catalog's, from the event").isEqualTo(98);

        ResponseEntity<JsonNode> twice = post(a("/orders/" + saleId + "/refund"), SELLER_A, refund("Again", item(POT, 1)));
        assertRefused(twice, HttpStatus.CONFLICT, "ALREADY_REFUNDED");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO pos_refunds (id, refund_number, order_id, store_id, shift_id, amount, reason, refund_method, status,
                                         created_by, cashier_name)
                SELECT gen_random_uuid(), 'KC-RF-DUPLICATE', order_id, store_id, shift_id, amount, reason, refund_method,
                       'COMPLETED', created_by, cashier_name FROM pos_refunds
                """)).as("POS-5: ux_pos_refund_completed").isInstanceOf(DataIntegrityViolationException.class);
        JsonNode row = get(a("/orders"), SELLER_A).getBody().at("/orders/0");
        assertThat(row.path("refundStatus").asText()).isEqualTo("PARTIAL");
        assertMoney(row, "refundedAmount", "11.36");
        assertRefused(post(a("/orders/" + saleId + "/void"), SELLER_A, Map.of()), HttpStatus.BAD_REQUEST, "ORDER_REFUNDED");
        JsonNode refunds = get(a("/refunds"), SELLER_A).getBody();
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).path("orderNumber").asText()).isEqualTo(sold.at("/order/orderNumber").asText());
        assertThat(get(v1("/refunds"), SELLER_A).getBody().get(0).at("/totalRefundAmount/amount").asText()).isEqualTo("11.36");
        assertThat(get(a("/refunds"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // POS-6: a void puts the stock back and takes the sale off the drawer; voiding again changes nothing.
        String second = post(a("/orders"), SELLER_A, sale("POS_CASH", SCARF, 4)).getBody().at("/order/id").asText();
        assertThat(STOCK.get(SCARF)).isEqualTo(96);
        assertMoney(currentShift(), "expectedCash", "97.64");
        assertThat(post(a("/orders/" + second + "/void"), SELLER_A, Map.of("reason", "x".repeat(501))).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post(a("/orders/" + second + "/void"), SELLER_B, Map.of()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode voided = post(v1("/orders/" + second + "/void"), SELLER_A, Map.of("reason", "Rang twice")).getBody();
        assertThat(voided.path("success").asBoolean()).isTrue();
        assertThat(voided.path("isVoided").asBoolean()).isTrue();
        assertThat(STOCK.get(SCARF)).as("POS-6").isEqualTo(100);
        shift = currentShift();
        assertMoney(shift, "expectedCash", "68.64");
        assertMoney(shift, "cashSales", "30.00");
        assertThat(shift.path("voidsCount").asInt()).isEqualTo(1);
        ResponseEntity<JsonNode> again = post(a("/orders/" + second + "/void"), SELLER_A, Map.of());
        assertThat(again.getStatusCode()).as("idempotent").isEqualTo(HttpStatus.OK);
        assertThat(again.getBody().path("voidReason").asText()).isEqualTo("Rang twice");
        assertThat(STOCK.get(SCARF)).isEqualTo(100);
        assertThat(currentShift().path("voidsCount").asInt()).isEqualTo(1);
        assertRefused(post(a("/orders/" + second + "/refund"), SELLER_A, refund("x", item(SCARF, 1))),
                HttpStatus.BAD_REQUEST, "ORDER_VOIDED");
        assertThat(get(a("/orders?status=CANCELLED"), SELLER_A).getBody().path("total").asInt()).isEqualTo(1);

        // A cash sale of a closed shift is refunded, not voided; a paid KHQR sale too.
        String third = post(a("/orders"), SELLER_A, sale("POS_CASH", POT, 1)).getBody().at("/order/id").asText();
        post(a("/shift/close"), SELLER_A, Map.of("actualCash", 76.64));
        assertRefused(post(a("/orders/" + third + "/refund"), SELLER_A, refund("Chipped", item(POT, 1))),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(post(a("/orders/" + third + "/void"), SELLER_A, Map.of()), HttpStatus.CONFLICT, "VOID_NOT_ALLOWED");
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 20));
        JsonNode khqrRefund = post(a("/orders/" + third + "/refund"), SELLER_A,
                Map.of("items", List.of(Map.of("productId", POT.toString(), "quantity", 1, "returnToInventory", false)),
                        "reason", "Chipped", "refundMethod", "STORE_CREDIT")).getBody();
        assertMoney(khqrRefund, "totalRefundAmount", "8.00");
        assertThat(khqrRefund.at("/items/0/returnToInventory").asBoolean()).isFalse();
        assertMoney(currentShift(), "expectedCash", "20.00");
        assertThat(get(a("/orders"), SELLER_A).getBody().toString()).contains("\"refundStatus\":\"FULL\"");

        // Events of this test, and the refund event's lines for catalog's restock.
        assertThat(eventTypes()).containsOnly(PosEvents.SALE_COMPLETED, PosEvents.REFUND_COMPLETED, PosEvents.SHIFT_CLOSED);
        String restock = jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE event_type = ? ORDER BY occurred_at, id LIMIT 1",
                String.class, PosEvents.REFUND_COMPLETED);
        JsonNode lines = readTree(restock).findValue("lines");
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).path("productId").asText()).isEqualTo(SILK.toString());
        assertThat(lines.get(0).path("returnToInventory").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------------ reports

    @Test
    @DisplayName("POS-9: the report sums the sales and refunds of the range; dates are whole Phnom Penh days")
    void reportBoundaries() {
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 0));
        CLOCK.set(Instant.parse("2026-12-24T17:00:00Z")); // 00:00 on the 25th in Phnom Penh
        String early = post(a("/orders"), SELLER_A, sale("POS_CASH", SILK, 1)).getBody().at("/order/id").asText();
        CLOCK.set(Instant.parse("2026-12-25T16:59:59.999Z")); // last moment of the 25th
        post(a("/orders"), SELLER_A, sale("POS_CASH", POT, 1));
        CLOCK.set(Instant.parse("2026-12-25T17:00:00Z")); // the 26th
        post(a("/orders"), SELLER_A, sale("POS_CASH", SCARF, 1));
        post(a("/orders/" + early + "/refund"), SELLER_A, refund("Late refund", item(SILK, 1)));

        JsonNode day = get(a("/reports?startDate=2026-12-25&endDate=2026-12-25"), SELLER_A).getBody();
        assertThat(day.path("totalOrders").asInt()).isEqualTo(2);
        assertMoney(day, "grossSales", "20.50");
        assertMoney(day, "totalRefunds", "0.00");
        assertThat(day.path("refundsCount").asInt()).as("the refund was made on the 26th").isZero();
        assertMoney(day, "netSales", "20.50");
        JsonNode next = get(a("/reports?startDate=2026-12-26&endDate=2026-12-26"), SELLER_A).getBody();
        assertThat(next.path("totalOrders").asInt()).isEqualTo(1);
        assertMoney(next, "grossSales", "7.25");
        assertMoney(next, "totalRefunds", "12.50");
        assertMoney(next, "netSales", "0.00");
        JsonNode exact = get(a("/reports?startDate=2026-12-24T17:00:00Z&endDate=2026-12-25T17:00:00Z"), SELLER_A).getBody();
        assertThat(exact.path("totalOrders").asInt()).as("a timestamp end is inclusive").isEqualTo(3);
        JsonNode all = get(v1("/reports"), SELLER_A).getBody();
        assertThat(all.path("totalOrders").asInt()).isEqualTo(3);
        assertThat(all.at("/grossSales/amount").asText()).isEqualTo("27.75");
        assertThat(all.path("topProducts")).hasSize(3);
        assertThat(all.path("recentShifts")).hasSize(1);
        assertThat(get(a("/reports?startDate=yesterday"), SELLER_A).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(get(a("/reports"), SELLER_B).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ------------------------------------------------------------------ a whole day

    @Test
    @DisplayName("Exit gate: open, 5 cash sales, 2 KHQR sales, a refund, a void, a movement, close; the report reconciles")
    void aFullShopDay() {
        post(a("/shift/open"), SELLER_A, Map.of("startingCash", 50));
        put(a("/khqr/settings"), SELLER_A, Map.of("bakongAccountId", "angkor@aba", "merchantName", "Angkor Silk"));
        Map<String, Object> first = sale("POS_CASH", SILK, 2);
        first.put("cashReceived", 30);
        assertMoney(post(a("/orders"), SELLER_A, first).getBody().path("receipt"), "change", "5.00");
        Map<String, Object> second = sale("POS_CASH", POT, 1);
        second.put("discountAmount", 1);
        second.put("taxAmount", 0.5);
        post(a("/orders"), SELLER_A, second);
        post(a("/orders"), SELLER_A, sale("POS_CASH", SCARF, 3));
        String fourth = post(a("/orders"), SELLER_A, sale("POS_CASH", SILK, 1, POT, 1)).getBody().at("/order/id").asText();
        String fifth = post(a("/orders"), SELLER_A, sale("POS_CASH", SCARF, 1)).getBody().at("/order/id").asText();
        String waiting = post(a("/orders"), SELLER_A, sale("POS_KHQR", POT, 2)).getBody().at("/khqr/tranId").asText();
        post(a("/khqr/simulate/" + waiting), SELLER_A, Map.of());
        String shown = post(a("/khqr/generate"), SELLER_A, Map.of("amount", 12.5)).getBody().path("tranId").asText();
        Map<String, Object> linked = sale("POS_KHQR", SILK, 1);
        linked.put("paymentTranId", shown);
        post(a("/orders"), SELLER_A, linked);
        post(a("/orders/" + fourth + "/refund"), SELLER_A, refund("Cracked", item(POT, 1)));
        post(a("/orders/" + fifth + "/void"), SELLER_A, Map.of("reason", "Customer left"));
        post(a("/shift/cash-movement"), SELLER_A, Map.of("type", "OUT", "amount", 5, "reason", "Supplies"));

        // 50 + (25 + 7.50 + 21.75 + 20.50 + 7.25 − 7.25) + 0 − 5 − 8 = 111.75
        JsonNode closed = post(a("/shift/close"), SELLER_A, Map.of("actualCash", 111.75)).getBody();
        assertMoney(closed, "cashSales", "74.75");
        assertMoney(closed, "khqrSales", "28.50");
        assertMoney(closed, "totalSales", "103.25");
        assertMoney(closed, "refundsTotal", "8.00");
        assertMoney(closed, "cashOut", "5.00");
        assertMoney(closed, "expectedCash", "111.75");
        assertMoney(closed, "variance", "0.00");
        assertThat(closed.path("returnsCount").asInt()).isEqualTo(1);
        assertThat(closed.path("voidsCount").asInt()).isEqualTo(1);
        assertThat(closed.path("orderIds")).hasSize(7);

        JsonNode report = get(a("/reports?startDate=2026-12-25&endDate=2026-12-25"), SELLER_A).getBody();
        assertThat(report.path("totalOrders").asInt()).isEqualTo(6);
        assertMoney(report, "grossSales", "103.25");
        assertMoney(report, "cashVolume", "74.75");
        assertMoney(report, "khqrVolume", "28.50");
        assertMoney(report, "totalRefunds", "8.00");
        assertMoney(report, "netSales", "95.25");
        assertMoney(report, "totalDiscounts", "1.00");
        assertMoney(report, "totalTax", "0.50");
        // Ties on units are broken by name, as in the legacy report; the voided scarf does not count.
        assertThat(report.at("/topProducts/0/name").asText()).isEqualTo("Clay Pot");
        assertThat(report.at("/topProducts/0/units").asInt()).isEqualTo(4);
        assertThat(report.at("/topProducts/1/name").asText()).isEqualTo("Silk Krama");
        assertThat(report.at("/topProducts/1/units").asInt()).isEqualTo(4);
        assertThat(report.at("/topProducts/2/units").asInt()).isEqualTo(3);
        assertThat(STOCK).containsEntry(SILK, 96).containsEntry(POT, 96).containsEntry(SCARF, 97);

        // BR-22 evidence: a POS sale publishes only pos.* events, and settlement listens to none of them.
        List<String> types = jdbc.queryForList("SELECT DISTINCT event_type FROM outbox_events", String.class);
        assertThat(types).isNotEmpty().allMatch(type -> type.startsWith("pos."));
        EventContract contract = EventContract.load();
        assertThat(contract.typesReceivedBy("payout-service")).noneMatch(type -> type.startsWith("pos."));
        assertThat(contract.typesReceivedBy("order-service")).noneMatch(type -> type.startsWith("pos."));
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'pos.sale.completed.v1'")).isEqualTo(7);
    }

    @Test
    void theDocumentedEventsAreTheOnesPublished() {
        EventContract contract = EventContract.load();
        Set<String> documented = new TreeSet<>();
        documented.addAll(contract.typesReceivedBy("pos-service"));
        documented.addAll(contract.typesSentBy("pos-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);
        for (String type : documented) {
            contract.examples(type).forEach(example -> assertThat(contract.violations(example.toString())).as(type).isEmpty());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static JsonNode readTree(String json) {
        try {
            return JSON.readTree(json);
        } catch (IOException broken) {
            throw new IllegalStateException(broken);
        }
    }

    private JsonNode currentShift() {
        return get(a("/shift"), SELLER_A).getBody();
    }

    private static Map<String, Object> sale(String method, Object... productsAndQuantities) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < productsAndQuantities.length; i += 2) {
            Map<String, Object> item = new HashMap<>();
            item.put("productId", productsAndQuantities[i].toString());
            item.put("quantity", productsAndQuantities[i + 1]);
            items.add(item);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("items", items);
        body.put("paymentMethod", method);
        return body;
    }

    private static Map<String, Object> item(UUID product, int quantity) {
        return Map.of("productId", product.toString(), "quantity", quantity);
    }

    @SafeVarargs
    private static Map<String, Object> refund(String reason, Map<String, Object>... items) {
        Map<String, Object> body = new HashMap<>();
        body.put("items", List.of(items));
        body.put("reason", reason);
        return body;
    }

    private static String a(String path) {
        return "/api/sellers/my-stores/" + STORE_A + "/pos" + path;
    }

    private static String b(String path) {
        return "/api/sellers/my-stores/" + STORE_B + "/pos" + path;
    }

    private static String v1(String path) {
        return "/api/v1/sellers/my-stores/" + STORE_A + "/pos" + path;
    }

    private static void assertMoney(JsonNode node, String field, String expected) {
        JsonNode value = node.path(field);
        BigDecimal amount = value.isObject() ? new BigDecimal(value.path("amount").asText()) : value.decimalValue();
        assertThat(amount).as(field).isEqualByComparingTo(expected);
    }

    private static void assertRefused(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(status);
        assertThat(code(response)).isEqualTo(code);
    }

    private static String code(ResponseEntity<JsonNode> response) {
        JsonNode body = response.getBody();
        return body.has("error") ? body.at("/error/code").asText() : body.path("code").asText();
    }

    private List<String> eventTypes() {
        return jdbc.queryForList("SELECT event_type FROM outbox_events ORDER BY occurred_at, id", String.class);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private ResponseEntity<JsonNode> get(String path, UUID user) {
        return exchange(HttpMethod.GET, path, user, null);
    }

    private ResponseEntity<JsonNode> post(String path, UUID user, Object body) {
        return exchange(HttpMethod.POST, path, user, body);
    }

    private ResponseEntity<JsonNode> put(String path, UUID user, Object body) {
        return exchange(HttpMethod.PUT, path, user, body);
    }

    private ResponseEntity<JsonNode> patch(String path, UUID user, Object body) {
        return exchange(HttpMethod.PATCH, path, user, body);
    }

    private ResponseEntity<JsonNode> exchange(HttpMethod method, String path, UUID user, Object body) {
        RestClient.RequestBodySpec request = client.method(method).uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtFactory.token(new TestUserFixture(user, TestUserRole.SELLER, 1)))
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.body(body);
        }
        return request.retrieve().toEntity(JsonNode.class);
    }

    // ------------------------------------------------------------------ stubs

    private static void product(UUID id, UUID store, String name, String price, int stock) {
        ObjectNode product = JSON.createObjectNode()
                .put("id", id.toString())
                .put("name", name)
                .put("price", new BigDecimal(price))
                .put("status", "ACTIVE")
                .put("sellerId", store.toString());
        PRODUCTS.put(id, product);
        STOCK.put(id, stock);
    }

    private static void store(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        UUID id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        if (STORE_A.equals(id)) {
            send(exchange, 200, storeJson(STORE_A, "Angkor Silk Studio", SELLER_A));
        } else if (STORE_B.equals(id)) {
            send(exchange, 200, storeJson(STORE_B, "Mekong Pottery", SELLER_B));
        } else {
            send(exchange, 404, "{}");
        }
    }

    private static String storeJson(UUID id, String name, UUID owner) {
        return "{\"id\":\"%s\",\"name\":\"%s\",\"slug\":\"s\",\"ownerId\":\"%s\"}".formatted(id, name, owner);
    }

    private static void products(HttpExchange exchange) throws IOException {
        JsonNode request = JSON.readTree(exchange.getRequestBody());
        ArrayNode found = JSON.createArrayNode();
        request.path("ids").forEach(id -> {
            ObjectNode product = PRODUCTS.get(UUID.fromString(id.asText()));
            if (product != null) {
                found.add(product.deepCopy().put("stock", STOCK.get(UUID.fromString(id.asText()))));
            }
        });
        send(exchange, 200, JSON.createObjectNode().set("products", found).toString());
    }

    private static synchronized void reserve(HttpExchange exchange) throws IOException {
        JsonNode request = JSON.readTree(exchange.getRequestBody());
        String orderId = request.path("orderId").asText();
        if (RESERVED.containsKey(orderId)) {
            send(exchange, 200, JSON.createObjectNode().set("lines", RESERVED.get(orderId)).toString());
            return;
        }
        Map<UUID, Integer> wanted = new LinkedHashMap<>();
        request.path("lines").forEach(line -> wanted.merge(UUID.fromString(line.path("productId").asText()),
                line.path("quantity").asInt(), Integer::sum));
        for (Map.Entry<UUID, Integer> entry : wanted.entrySet()) {
            int available = STOCK.getOrDefault(entry.getKey(), 0);
            if (available < entry.getValue()) {
                send(exchange, 409, """
                        {"error":{"code":"INSUFFICIENT_STOCK","message":"Insufficient stock",
                         "details":{"available":%d,"requested":%d}}}""".formatted(available, entry.getValue()));
                return;
            }
        }
        ArrayNode lines = JSON.createArrayNode();
        request.path("lines").forEach(line -> {
            UUID id = UUID.fromString(line.path("productId").asText());
            int quantity = line.path("quantity").asInt();
            STOCK.merge(id, -quantity, Integer::sum);
            BigDecimal price = PRODUCTS.get(id).path("price").decimalValue();
            lines.addObject().put("productId", id.toString()).put("name", PRODUCTS.get(id).path("name").asText())
                    .put("price", price).put("quantity", quantity).put("subtotal", price.multiply(BigDecimal.valueOf(quantity)));
        });
        RESERVED.put(orderId, lines);
        send(exchange, 200, JSON.createObjectNode().set("lines", lines).toString());
    }

    private static synchronized void release(HttpExchange exchange) throws IOException {
        String orderId = JSON.readTree(exchange.getRequestBody()).path("orderId").asText();
        ArrayNode lines = RESERVED.get(orderId);
        boolean released = lines != null;
        if (lines != null && RELEASED.add(orderId)) {
            lines.forEach(line -> STOCK.merge(UUID.fromString(line.path("productId").asText()), line.path("quantity").asInt(),
                    Integer::sum));
        }
        send(exchange, 200, "{\"released\":" + released + "}");
    }

    /** payment-service's {@code /internal/payments/pos-khqr}: Bakong only, PayWay is off. */
    private static synchronized void payment(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String rest = path.substring("/internal/payments/pos-khqr".length());
        if (rest.isEmpty() && "POST".equals(exchange.getRequestMethod())) {
            JsonNode request = JSON.readTree(exchange.getRequestBody());
            if (!"BAKONG".equals(request.path("mode").asText())) {
                send(exchange, 409, "{\"error\":{\"code\":\"KHQR_NOT_SET_UP\",\"message\":\"PayWay is off\"}}");
                return;
            }
            ObjectNode created = JSON.createObjectNode()
                    .put("tranId", request.path("tranId").asText())
                    .put("storeId", request.path("storeId").asText())
                    .put("mode", "BAKONG")
                    .put("amount", request.path("amount").decimalValue())
                    .put("currency", "USD")
                    .put("qrString", request.path("qrString").asText())
                    .put("expiresAt", request.path("expiresAt").asText())
                    .put("status", "PENDING");
            KHQR.put(created.path("tranId").asText(), created);
            send(exchange, 200, created.toString());
            return;
        }
        String[] parts = rest.substring(1).split("/");
        ObjectNode found = KHQR.get(parts[0]);
        if (parts.length == 1) {
            String query = exchange.getRequestURI().getQuery();
            if (found == null || query == null || !query.contains(found.path("storeId").asText())) {
                send(exchange, 404, "{\"error\":{\"code\":\"NOT_FOUND\"}}");
                return;
            }
            send(exchange, 200, found.toString());
            return;
        }
        JsonNode confirm = JSON.readTree(exchange.getRequestBody());
        if (found == null || !found.path("storeId").asText().equals(confirm.path("storeId").asText())) {
            send(exchange, 404, "{\"error\":{\"code\":\"NOT_FOUND\"}}");
            return;
        }
        if ("EXPIRED".equals(found.path("status").asText())) {
            send(exchange, 409, "{\"error\":{\"code\":\"KHQR_EXPIRED\"}}");
            return;
        }
        if (!"PAID".equals(found.path("status").asText())) {
            found.put("status", "PAID").put("paidAt", CLOCK.instant().toString())
                    .put("confirmedBy", confirm.path("source").asText());
        }
        send(exchange, 200, found.toString());
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    static final class MutableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
