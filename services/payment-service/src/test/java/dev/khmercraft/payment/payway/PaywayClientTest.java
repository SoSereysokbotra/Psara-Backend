package dev.khmercraft.payment.payway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.payment.config.PaywayProperties;
import dev.khmercraft.payment.payway.PaywayClient.CheckOutcome;
import dev.khmercraft.payment.payway.PaywayClient.ItemLine;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseRequest;
import dev.khmercraft.payment.payway.PaywayClient.PurchaseResult;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.cloud.client.circuitbreaker.ConfigBuilder;
import org.springframework.web.client.RestClient;

/** The adapter against the answers ABA documents and the ones its sandbox gave on 2026-12-23. */
class PaywayClientTest {

    private static final String KEY = "test-payway-secret-key";
    private static final Instant NOW = Instant.parse("2026-12-23T09:15:22Z");
    private static final Pattern PART =
            Pattern.compile("name=\"([^\"]+)\"(?:\r\n[^\r]+)*\r\n\r\n(.*?)\r\n--", Pattern.DOTALL);

    private final AtomicInteger outages = new AtomicInteger();
    private HttpServer payway;
    private int status = 200;
    private String answer = "";
    private String received = "";
    private PaywayClient client;

    @BeforeEach
    void start() throws IOException {
        payway = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        payway.createContext("/", exchange -> {
            received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        payway.start();
        String baseUrl = "http://localhost:" + payway.getAddress().getPort();
        client = new PaywayClient(
                RestClient.create(baseUrl),
                new PaywayProperties(true, baseUrl, "ec_khmercraft", KEY, "https://api/cb", "https://ok", "https://cancel"),
                new CountingBreakers(),
                new ObjectMapper(),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void stop() {
        payway.stop(0);
    }

    @Test
    void readsTheDocumentedAnswerWithoutAnImage() {
        answer = """
                {"status":{"code":"00","message":"Success!","tran_id":"KC1"},"qr_string":"00020101021230510016abaakhppxxx",
                 "abapay_deeplink":"abamobilebank://ababank.com?type=payway","checkout_qr_url":"https://checkout/x"}""";

        PurchaseResult result = client.purchase(request(line(1)));

        assertThat(result.qrString()).isEqualTo("00020101021230510016abaakhppxxx");
        assertThat(result.qrImage()).isNull();
        assertThat(result.deeplink()).isEqualTo("abamobilebank://ababank.com?type=payway");
        assertThat(result.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
    }

    @Test
    void readsTheKhqrApiAnswerWithItsNumericCode() {
        answer = """
                {"status":{"code":0,"message":"Success."},"qrString":"000201","qrImage":"data:image/png;base64,iVBOR",
                 "abapay_deeplink":"abamobilebank://x","app_store":"https://apps","play_store":"https://play"}""";

        PurchaseResult result = client.purchase(request(line(1)));

        assertThat(result.qrString()).isEqualTo("000201");
        assertThat(result.qrImage()).startsWith("data:image/png");
        assertThat(result.playStore()).isEqualTo("https://play");
    }

    @Test
    void anAnswerWithoutAQrIsAFailureAndNotAnEmptyPaymentPage() {
        answer = "{\"status\":{\"code\":\"00\",\"message\":\"Success!\"}}";

        assertFailed(() -> client.purchase(request(line(1))), "PayWay did not return a payment QR");
    }

    @Test
    void aRefusalWithHttp403IsAnAnswerAndNoOutage() {
        status = 403;
        answer = "{\"status\":{\"version\":\"v3\",\"code\":21,\"message\":\"End of API lifetime.\",\"lang\":\"en\"}}";
        assertFailed(() -> client.purchase(request(line(1))), "PayWay rejected payment request");

        answer = "{\"status\":{\"code\":5,\"message\":\"wrong hash\"}}";
        assertFailed(() -> client.checkTransaction("KC1"), "PayWay status lookup rejected");
        assertThat(outages).hasValue(0);

        status = 500;
        assertFailed(() -> client.checkTransaction("KC1"), "PayWay status check failed");
        assertThat(outages).hasValue(1);
    }

    @Test
    void mapsTheLookupOutcomes() {
        answer = "{\"status\":{\"code\":6,\"message\":\"tran_id not found\"}}";
        assertThat(client.checkTransaction("KC1").outcome()).isEqualTo(CheckOutcome.PENDING);

        Map<Integer, CheckOutcome> outcomes = Map.of(
                0, CheckOutcome.PAID, 2, CheckOutcome.PENDING, 3, CheckOutcome.FAILED,
                4, CheckOutcome.REFUNDED, 7, CheckOutcome.FAILED);
        outcomes.forEach((code, outcome) -> {
            answer = "{\"data\":{\"payment_status_code\":" + code + ",\"apv\":\"1\"},\"status\":{\"code\":\"00\"}}";
            assertThat(client.checkTransaction("KC1").outcome()).isEqualTo(outcome);
        });
    }

    @Test
    void signsWhatItSendsAndKeepsAbaLimits() throws IOException {
        answer = "{\"status\":{\"code\":\"00\"},\"qr_string\":\"000201\"}";

        client.purchase(new PurchaseRequest("KC1", new BigDecimal("42"), line(60), "ស".repeat(160), "Chan", null,
                "+855 12 345 678 ext 90210"));

        Map<String, String> sent = parts(received);
        assertThat(sent).containsEntry("amount", "42.00").containsEntry("currency", "USD").containsEntry("lifetime", "30")
                .containsEntry("payment_option", "abapay_khqr_deeplink").doesNotContainKeys("phone", "email", "shipping");
        assertThat(sent.get("firstname")).hasSize(100);
        JsonNode items = new ObjectMapper().readTree(Base64.getDecoder().decode(sent.get("items")));
        assertThat(items).hasSize(50);
        String signed = String.join("", PaywaySigner.PURCHASE_FIELD_ORDER.stream().map(f -> sent.getOrDefault(f, "")).toList());
        assertThat(PaywaySigner.verifyHmac(signed, sent.get("hash"), KEY)).isTrue();
    }

    private static void assertFailed(Supplier<?> call, String message) {
        assertThatThrownBy(call::get).isInstanceOfSatisfying(PlatformException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.PAYWAY_REQUEST_FAILED);
            assertThat(failure).hasMessage(message);
        });
    }

    private static List<ItemLine> line(int count) {
        return Collections.nCopies(count, new ItemLine("Silk Krama", 1, new BigDecimal("42.00")));
    }

    private static PurchaseRequest request(List<ItemLine> items) {
        return new PurchaseRequest("KC1", new BigDecimal("42.00"), items, "Sokha", "Chan", null, "+85512345678");
    }

    private static Map<String, String> parts(String multipart) {
        Map<String, String> fields = new LinkedHashMap<>();
        Matcher part = PART.matcher(multipart);
        while (part.find()) {
            fields.put(part.group(1), part.group(2));
        }
        return fields;
    }

    /** Runs the call directly and counts what a real breaker would count as an outage. */
    private final class CountingBreakers extends CircuitBreakerFactory<Object, ConfigBuilder<Object>> {

        @Override
        public CircuitBreaker create(String id) {
            return new CircuitBreaker() {
                @Override
                public <T> T run(Supplier<T> toRun, Function<Throwable, T> fallback) {
                    try {
                        return toRun.get();
                    } catch (RuntimeException outage) {
                        outages.incrementAndGet();
                        throw outage;
                    }
                }
            };
        }

        @Override
        protected ConfigBuilder<Object> configBuilder(String id) {
            return Object::new;
        }

        @Override
        public void configureDefault(Function<String, Object> defaultConfiguration) {
            // Nothing to configure.
        }
    }
}
