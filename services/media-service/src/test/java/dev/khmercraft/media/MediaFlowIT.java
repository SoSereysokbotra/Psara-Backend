package dev.khmercraft.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class MediaFlowIT extends AbstractIntegrationTest {

    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000401");
    private static final UUID OTHER = UUID.fromString("018f0000-0000-7000-8000-000000000402");

    private static HttpServer s3Server;
    private static final Map<String, byte[]> objects = new ConcurrentHashMap<>();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void startMockS3() throws IOException {
        s3Server = HttpServer.create(new InetSocketAddress(0), 0);
        s3Server.createContext("/khmercraft-media/", exchange -> {
            String key = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("PUT".equals(method)) {
                objects.put(key, exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
                return;
            }
            if ("GET".equals(method)) {
                byte[] data = objects.get(key);
                if (data == null) {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                    return;
                }
                exchange.sendResponseHeaders(200, data.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(data);
                }
                return;
            }
            if ("DELETE".equals(method)) {
                objects.remove(key);
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
        });
        s3Server.start();
    }

    @AfterAll
    static void stopMockS3() {
        if (s3Server != null) {
            s3Server.stop(0);
        }
    }

    @DynamicPropertySource
    static void s3Props(DynamicPropertyRegistry registry) {
        String endpoint = "http://localhost:" + s3Server.getAddress().getPort();
        registry.add("khmercraft.media.s3-endpoint", () -> endpoint);
        registry.add("khmercraft.media.cdn-base-url", () -> endpoint + "/khmercraft-media");
    }

    @BeforeEach
    void resetObjects() {
        objects.clear();
        cleanDb();
    }

    @AfterEach
    void cleanDb() {
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM upload_sessions");
        jdbcTemplate.update("DELETE FROM media_variants");
        jdbcTemplate.update("DELETE FROM media_assets");
    }

    @Test
    void presignValidationCompleteVariantsInUseDeleteAndFromDataUriWork() throws Exception {
        // Reject >5MB (413), SVG/HTML/double-extension (415).
        assertThat(call(HttpMethod.POST, "/api/media/presign", Map.of(
                "filename", "huge.jpg", "contentType", "image/jpeg", "byteSize", 6_000_000L), SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(call(HttpMethod.POST, "/api/media/presign", Map.of(
                "filename", "evil.svg", "contentType", "image/svg+xml", "byteSize", 1024L), SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(call(HttpMethod.POST, "/api/media/presign", Map.of(
                "filename", "shell.php.jpg", "contentType", "image/jpeg", "byteSize", 1024L), SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);

        // Valid presign.
        byte[] pngBytes = samplePng(800, 600);
        ResponseEntity<JsonNode> presign = call(HttpMethod.POST, "/api/media/presign", Map.of(
                "filename", "krama.png", "contentType", "image/png",
                "byteSize", (long) pngBytes.length, "kind", "IMAGE"), SELLER);
        assertThat(presign.getStatusCode()).isEqualTo(HttpStatus.OK);
        UUID mediaId = UUID.fromString(presign.getBody().path("mediaId").asText());
        String uploadUrl = presign.getBody().path("uploadUrl").asText();
        assertThat(uploadUrl).contains("X-Amz-Signature=");

        // Complete before upload -> 409 UPLOAD_NOT_FOUND.
        assertThat(call(HttpMethod.POST, "/api/media/" + mediaId + "/complete", null, SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Simulate client PUT to S3 key, then complete.
        String storageKey = jdbcTemplate.queryForObject(
                "SELECT storage_key FROM media_assets WHERE id = ?", String.class, mediaId);
        objects.put("/khmercraft-media/" + storageKey, pngBytes);

        // Foreign user cannot complete (404).
        assertThat(call(HttpMethod.POST, "/api/media/" + mediaId + "/complete", null, OTHER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> completed = call(
                HttpMethod.POST, "/api/media/" + mediaId + "/complete", null, SELLER);
        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode media = completed.getBody().path("media");
        assertThat(media.path("status").asText()).isEqualTo("READY");
        assertThat(media.path("width").asInt()).isEqualTo(800);
        assertThat(media.path("height").asInt()).isEqualTo(600);
        assertThat(media.at("/variants/thumb").asText()).contains("/thumb.png");
        assertThat(media.at("/variants/card").asText()).contains("/card.png");
        assertThat(media.at("/variants/full").asText()).contains("/full.png");

        Integer readyOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'media.ready.v1'", Integer.class);
        assertThat(readyOutbox).isEqualTo(1);

        // Public GET /api/media/{id} works without auth.
        assertThat(http.getForEntity("/api/media/" + mediaId, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // MEDIA_IN_USE guard on delete -> 409, then clear flag -> 204.
        jdbcTemplate.update("UPDATE media_assets SET in_use = TRUE WHERE id = ?", mediaId);
        assertThat(call(HttpMethod.DELETE, "/api/media/" + mediaId, null, SELLER).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        jdbcTemplate.update("UPDATE media_assets SET in_use = FALSE WHERE id = ?", mediaId);
        assertThat(call(HttpMethod.DELETE, "/api/media/" + mediaId, null, SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        // Internal from-data-uri converts legacy base64 data URI to S3 + variants.
        String dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngBytes);
        HttpHeaders internalHeaders = new HttpHeaders();
        internalHeaders.setContentType(MediaType.APPLICATION_JSON);
        internalHeaders.set(ServiceTokens.HEADER,
                new ServiceTokens("catalog-service", SERVICE_TOKEN_SECRET, Clock.systemUTC()).mint("media-service"));
        ResponseEntity<JsonNode> migrated = http.exchange(
                "/internal/media/from-data-uri",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("ownerUserId", SELLER, "dataUri", dataUri), internalHeaders),
                JsonNode.class);
        assertThat(migrated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(migrated.getBody().path("url").asText()).doesNotStartWith("data:");
        assertThat(migrated.getBody().at("/variants/full").asText()).contains("/full.png");

        // BUG-042: a PDF receipt is stored when the caller asks for a DOCUMENT, and refused as an image.
        String pdf = "data:application/pdf;base64," + Base64.getEncoder().encodeToString(
                "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        ResponseEntity<JsonNode> receipt = http.exchange("/internal/media/from-data-uri", HttpMethod.POST,
                new HttpEntity<>(Map.of("ownerUserId", SELLER, "dataUri", pdf, "kind", "DOCUMENT"), internalHeaders),
                JsonNode.class);
        assertThat(receipt.getStatusCode()).as(String.valueOf(receipt.getBody())).isEqualTo(HttpStatus.OK);
        assertThat(receipt.getBody().path("url").asText()).endsWith(".pdf");
        assertThat(jdbcTemplate.queryForObject("SELECT kind FROM media_assets WHERE id = ?::uuid", String.class,
                receipt.getBody().path("id").asText())).isEqualTo("DOCUMENT");

        ResponseEntity<JsonNode> asImage = http.exchange("/internal/media/from-data-uri", HttpMethod.POST,
                new HttpEntity<>(Map.of("ownerUserId", SELLER, "dataUri", pdf), internalHeaders), JsonNode.class);
        assertThat(asImage.getStatusCode()).as("the default is an image").isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        ResponseEntity<JsonNode> unknownKind = http.exchange("/internal/media/from-data-uri", HttpMethod.POST,
                new HttpEntity<>(Map.of("ownerUserId", SELLER, "dataUri", pdf, "kind", "VIDEO"), internalHeaders),
                JsonNode.class);
        assertThat(unknownKind.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(unknownKind.getBody().at("/error/details/kind").asText()).isEqualTo("must be IMAGE or DOCUMENT");
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Object body, UUID userId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(userId, TestUserRole.SELLER, 1)));
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static byte[] samplePng(int width, int height) throws IOException {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
