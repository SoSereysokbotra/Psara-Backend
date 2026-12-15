package dev.khmercraft.auth;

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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * The committed OpenAPI contract is the machine-readable half of API_CONTRACT_STRATEGY (C-10): it
 * must describe exactly what this service serves, so a controller change that is not re-exported
 * fails here instead of drifting silently.
 *
 * <p>Regenerate after an intended change by running this test with
 * {@code OPENAPI_CONTRACT_EXPORT=true} (full command in API_CONTRACT_STRATEGY);
 * review the diff before committing it. springdoc derives {@code servers} from the random test
 * port, so it is replaced with the stable gateway URL — the contract describes paths, not a host.
 *
 * <p>The document is off by default (§20.14, non-production only), so this context opts in.
 */
@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
class OpenApiContractIT extends AbstractIntegrationTest {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory()
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES));

    @Autowired
    private TestRestTemplate http;

    @Test
    void committedContractMatchesTheServedDocument() throws IOException {
        JsonNode live = normalize(http.getForObject("/v3/api-docs", JsonNode.class));

        // Both path families are part of the contract (C-1), so a missing alias fails even when
        // the committed file happens to agree with the reduced document.
        assertThat(live.path("paths").has("/auth/login")).isTrue();
        assertThat(live.path("paths").has("/api/v1/auth/login")).isTrue();
        assertThat(live.path("paths").has("/api/v1/admin/users")).isTrue();
        assertThat(live.path("paths").has("/.well-known/jwks.json")).isTrue();

        Path contract = contractPath();
        if ("true".equalsIgnoreCase(System.getenv("OPENAPI_CONTRACT_EXPORT"))) {
            Files.createDirectories(contract.getParent());
            Files.writeString(contract, YAML.writeValueAsString(live), StandardCharsets.UTF_8);
            return;
        }

        JsonNode committed = normalize(YAML.readTree(Files.readString(contract, StandardCharsets.UTF_8)));
        assertThat(committed)
                .as("contracts/openapi/auth-service.yaml is stale; re-export it "
                        + "(OPENAPI_CONTRACT_EXPORT=true) and review the diff")
                .isEqualTo(live);
    }

    /**
     * The drift test compares the document with itself, so it cannot notice a wrong status: springdoc
     * assumes 200 for any {@code ResponseEntity} unless the handler says otherwise. These are the
     * §20.1/§20.16 operations whose success status is not 200.
     */
    @Test
    void successStatusesFollowTheSpec() {
        JsonNode paths = http.getForObject("/v3/api-docs", JsonNode.class).path("paths");
        Map<String, List<String>> expected = Map.of(
                "201", List.of("post /auth/register", "post /auth/register-seller", "post /api/addresses",
                        "post /api/wishlist"),
                "204", List.of("delete /api/addresses/{id}", "delete /api/wishlist/{productId}"),
                "302", List.of("get /auth/google", "get /auth/google/callback", "get /auth/telegram",
                        "get /auth/telegram/callback"));

        expected.forEach((status, operations) -> operations.forEach(operation -> {
            String[] methodAndPath = operation.split(" ");
            JsonNode responses = paths.path(methodAndPath[1]).path(methodAndPath[0]).path("responses");
            assertThat(responses.has(status)).as("%s documents %s", operation, status).isTrue();
            assertThat(responses.has("200")).as("%s must not document 200", operation).isFalse();
        }));
    }

    private static JsonNode normalize(JsonNode document) {
        ObjectNode copy = document.deepCopy();
        copy.putArray("servers")
                .addObject()
                .put("url", "https://api.khmercraft.com")
                .put("description", "KhmerCraft API gateway");
        return copy;
    }

    /** The repository root is the nearest ancestor that contains the contracts directory. */
    private static Path contractPath() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root (contracts/)");
        }
        return directory.resolve("contracts").resolve("openapi").resolve("auth-service.yaml");
    }
}
