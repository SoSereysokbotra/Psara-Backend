package dev.khmercraft.pos;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
class OpenApiContractIT extends AbstractIntegrationTest {

    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000c11");
    private static final UUID STORE = UUID.fromString("018f0000-0000-7000-8000-000000000ca1");
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

    @Autowired
    private TestRestTemplate http;

    @Test
    @DisplayName("POS-12: the KHQR simulation is absent outside the dev profile")
    void simulationIsAbsentOutsideDev() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(SELLER, TestUserRole.SELLER, 1)));
        for (String path : new String[] {
            "/api/sellers/my-stores/" + STORE + "/pos/khqr/simulate/KC-POS-261225-ABC123",
            "/api/v1/sellers/my-stores/" + STORE + "/pos/khqr/simulate/KC-POS-261225-ABC123",
        }) {
            ResponseEntity<String> response = http.exchange(path, HttpMethod.POST, new HttpEntity<>(headers), String.class);
            assertThat(response.getStatusCode()).as(path).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void committedContractMatchesTheServedDocument() throws IOException {
        JsonNode live = normalize(http.getForObject("/v3/api-docs", JsonNode.class));
        String legacy = "/api/sellers/my-stores/{storeId}/pos";
        String v1 = "/api/v1/sellers/my-stores/{storeId}/pos";
        for (String suffix : new String[] {
            "/registers", "/registers/{registerId}", "/shift", "/shift/open", "/shift/close", "/shift/cash-movement", "/shifts",
            "/orders", "/orders/{orderId}/refund", "/orders/{orderId}/void", "/refunds", "/reports", "/khqr/settings",
            "/khqr/generate", "/khqr/check/{tranId}",
        }) {
            assertThat(live.path("paths").has(legacy + suffix)).as(legacy + suffix).isTrue();
            assertThat(live.path("paths").has(v1 + suffix)).as(v1 + suffix).isTrue();
        }
        assertThat(live.toString()).as("POS-12: the simulation is not documented").doesNotContain("simulate");

        Path contract = contractPath();
        if ("true".equalsIgnoreCase(System.getenv("OPENAPI_CONTRACT_EXPORT"))) {
            Files.createDirectories(contract.getParent());
            Files.writeString(contract, YAML.writeValueAsString(live), StandardCharsets.UTF_8);
            return;
        }

        JsonNode committed = normalize(YAML.readTree(Files.readString(contract, StandardCharsets.UTF_8)));
        assertThat(committed)
                .as("contracts/openapi/pos-service.yaml is stale")
                .isEqualTo(live);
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
        return directory.resolve("contracts").resolve("openapi").resolve("pos-service.yaml");
    }
}
