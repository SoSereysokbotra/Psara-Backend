package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "springdoc.api-docs.enabled=true",
    "spring.rabbitmq.listener.simple.auto-startup=false",
})
class OpenApiContractIT extends AbstractIntegrationTest {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

    @Autowired
    private TestRestTemplate http;

    @Test
    void committedContractMatchesTheServedDocument() throws IOException {
        JsonNode live = normalize(http.getForObject("/v3/api-docs", JsonNode.class));
        JsonNode paths = live.path("paths");
        assertThat(paths.has("/api/orders")).isTrue();
        assertThat(paths.has("/api/orders/my-orders")).isTrue();
        assertThat(paths.has("/api/orders/seller")).isTrue();
        assertThat(paths.has("/api/orders/{idOrNumber}")).isTrue();
        assertThat(paths.has("/api/orders/{id}/status")).isTrue();
        assertThat(paths.has("/api/sellers/my-stores/{storeId}/orders")).isTrue();
        assertThat(paths.has("/api/sellers/my-stores/{storeId}/customers")).isTrue();
        assertThat(paths.has("/api/sellers/my-stores/{storeId}/customers/{customerId}")).isTrue();
        assertThat(paths.has("/api/admin/orders")).isTrue();
        assertThat(paths.has("/api/v1/orders")).isTrue();
        assertThat(paths.has("/api/v1/orders/my-orders")).isTrue();
        assertThat(paths.has("/api/v1/orders/seller")).isTrue();
        assertThat(paths.has("/api/v1/orders/{idOrNumber}")).isTrue();
        assertThat(paths.has("/api/v1/orders/{id}/status")).isTrue();
        assertThat(paths.has("/api/v1/sellers/my-stores/{storeId}/orders")).isTrue();
        assertThat(paths.has("/api/v1/sellers/my-stores/{storeId}/customers")).isTrue();
        assertThat(paths.has("/api/v1/sellers/my-stores/{storeId}/customers/{customerId}")).isTrue();
        assertThat(paths.has("/api/v1/admin/orders")).isTrue();

        assertThat(paths.has("/api/orders/admin")).isFalse();
        assertThat(paths.has("/api/orders/seller/customers")).isFalse();
        assertThat(paths.has("/api/orders/seller/customers/{buyerId}")).isFalse();
        assertThat(paths.has("/api/v1/orders/admin")).isFalse();
        assertThat(paths.has("/api/v1/orders/seller/customers")).isFalse();
        assertThat(paths.has("/internal/orders/{id}")).isFalse();

        Path contract = contractPath();
        if ("true".equalsIgnoreCase(System.getenv("OPENAPI_CONTRACT_EXPORT"))) {
            Files.createDirectories(contract.getParent());
            Files.writeString(contract, YAML.writeValueAsString(live), StandardCharsets.UTF_8);
            return;
        }

        JsonNode committed = normalize(YAML.readTree(Files.readString(contract, StandardCharsets.UTF_8)));
        assertThat(committed).as("contracts/openapi/order-service.yaml is stale").isEqualTo(live);
    }

    private static JsonNode normalize(JsonNode document) {
        ObjectNode copy = document.deepCopy();
        copy.putArray("servers")
                .addObject()
                .put("url", "https://api.khmercraft.com")
                .put("description", "Psara API gateway");
        return copy;
    }

    private static Path contractPath() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root (contracts/)");
        }
        return directory.resolve("contracts").resolve("openapi").resolve("order-service.yaml");
    }
}
