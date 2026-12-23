package dev.khmercraft.test.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * P13-T7: Fast, Docker-free contract suite checks that run in CI on every contract or service change.
 * Covers golden response fixtures (well-formed JSON + §19.6 invariants), AsyncAPI cross-service event
 * registration, and OpenAPI/gateway-routes completeness.
 *
 * <p>TODO(decision): Pact consumer/provider verification (Pact broker vs OpenAPI + internal fixtures and the exact
 * consumer-provider pairs across Q-01 vs TEST_STRATEGY.md §5) remains undecided. See Q-01 and Q-134 in
 * docs/decisions/open-questions.md.
 */
class ContractSuiteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    @Test
    void everyGoldenFixtureIsValidUtf8JsonWithoutBom() throws IOException {
        Path fixturesDir = repositoryRoot().resolve("contracts/fixtures");
        assertThat(fixturesDir).isDirectory();
        List<Path> jsonFiles;
        try (Stream<Path> walk = Files.walk(fixturesDir)) {
            jsonFiles = walk.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        assertThat(jsonFiles).isNotEmpty();

        for (Path file : jsonFiles) {
            byte[] bytes = Files.readAllBytes(file);
            boolean hasBom = bytes.length >= 3
                    && bytes[0] == (byte) 0xEF
                    && bytes[1] == (byte) 0xBB
                    && bytes[2] == (byte) 0xBF;
            assertThat(hasBom).as(file + " must not contain a UTF-8 BOM").isFalse();
            String raw = new String(bytes, StandardCharsets.UTF_8);
            assertThat(raw.trim()).as(file + " must not be empty").isNotEmpty();
            JsonNode tree = JSON.readTree(raw);
            assertThat(tree).as(file + " must parse cleanly").isNotNull();
        }
    }

    @Test
    void keySpec196AndInternalGoldenFixturesAreCommitted() throws IOException {
        Path fixturesDir = repositoryRoot().resolve("contracts/fixtures");

        JsonNode authSession = JSON.readTree(Files.readString(fixturesDir.resolve("auth/session-response.json")));
        assertThat(authSession.has("token")).isTrue();
        assertThat(authSession.has("accessToken")).isTrue();

        JsonNode catalogList = JSON.readTree(Files.readString(fixturesDir.resolve("catalog/product-list-response.json")));
        JsonNode firstProduct = catalogList.path("products").get(0);
        assertThat(firstProduct.path("image").isNull()).isTrue();
        assertThat(firstProduct.path("hasImage").asBoolean()).isTrue();
        assertThat(firstProduct.path("images").isArray()).isTrue();
        assertThat(firstProduct.path("variants").isArray()).isTrue();

        JsonNode activeSlides = JSON.readTree(
                Files.readString(fixturesDir.resolve("promotion/active-slides-response.json")));
        assertThat(activeSlides.isArray()).isTrue();
        assertThat(activeSlides).hasSize(5);
        assertThat(activeSlides.get(0).path("isDefault").asBoolean()).isTrue();
        assertThat(activeSlides.get(0).path("targetUrl").asText()).startsWith("/");

        for (String internalFixture : List.of(
                "internal/products-batch-response.json",
                "internal/seller-onboarding-response.json",
                "internal/sellers-response.json",
                "internal/store-response.json",
                "internal/stores-by-owner-response.json",
                "internal/user-response.json")) {
            assertThat(fixturesDir.resolve(internalFixture)).isRegularFile();
        }
    }

    @Test
    void everyServicesEventTypesMatchTheAsyncApiContract() throws IOException {
        Path root = repositoryRoot();
        EventContract contract = EventContract.load();

        for (String folder : List.of("services", "platform-services")) {
            Path group = root.resolve(folder);
            if (!Files.isDirectory(group)) {
                continue;
            }
            List<Path> modules;
            try (Stream<Path> dirs = Files.list(group)) {
                modules = dirs.filter(Files::isDirectory).sorted().toList();
            }
            for (Path module : modules) {
                Path srcMain = module.resolve("src/main/java");
                if (!Files.isDirectory(srcMain)) {
                    continue;
                }
                String serviceName = module.getFileName().toString();
                Set<String> declared = new TreeSet<>();
                declared.addAll(contract.typesSentBy(serviceName));
                declared.addAll(contract.typesReceivedBy(serviceName));
                assertThat(EventContract.typesNamedIn(srcMain))
                        .as("Event types in %s must match contracts/asyncapi/khmercraft-events.yaml", serviceName)
                        .isEqualTo(declared);
            }
        }
    }

    @Test
    void everyGatewayRouteServiceHasACommittedOpenApiContract() throws IOException {
        Path root = repositoryRoot();
        Path routeTable = root.resolve("platform-services/gateway/src/main/resources/gateway-routes.yml");
        Path openApiDir = root.resolve("contracts/openapi");

        JsonNode table = YAML.readTree(routeTable.toFile());
        assertThat(table.isObject()).isTrue();
        Set<String> routedServices = new TreeSet<>();
        table.fieldNames().forEachRemaining(routedServices::add);
        assertThat(routedServices).isNotEmpty();

        for (String service : routedServices) {
            assertThat(openApiDir.resolve(service + ".yaml"))
                    .as("Committed OpenAPI contract missing for routed service " + service)
                    .isRegularFile();
        }
    }

    private static Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate repository root (contracts/)");
        }
        return directory;
    }
}
