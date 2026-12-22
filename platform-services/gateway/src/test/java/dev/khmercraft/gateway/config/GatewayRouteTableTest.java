package dev.khmercraft.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * P13-T1: {@code gateway-routes.yml} is exactly the public paths of {@code contracts/openapi/*.yaml}, so the gateway
 * cannot fall behind a service's contract. Run with {@code GATEWAY_ROUTES_EXPORT=true} to rewrite the file after a
 * contract changes.
 */
class GatewayRouteTableTest {

    /**
     * Paths a contract declares that the gateway keeps on the legacy upstream (Q-127). The JWKS document stays with
     * the token issuer that signs today's sessions; it moves with the auth cutover runbook, not with a route switch.
     */
    private static final Set<String> KEPT_ON_LEGACY = Set.of("/.well-known/jwks.json");

    private static final String HEADER = """
            # Generated from contracts/openapi/*.yaml by GatewayRouteTableTest. Do not edit by hand:
            # run the gateway tests with GATEWAY_ROUTES_EXPORT=true after a contract changes.
            # Each public path reaches the one service whose contract declares it (spec 20.15, P13-T1, Q-127).
            """;

    @Test
    void theRouteTableIsTheContractsPaths() throws IOException {
        Path repository = repositoryRoot();
        String expected = render(contractPaths(repository.resolve("contracts").resolve("openapi")));
        Path committed = repository.resolve("platform-services/gateway/src/main/resources")
                .resolve(RouteTable.RESOURCE);

        if ("true".equalsIgnoreCase(System.getenv("GATEWAY_ROUTES_EXPORT"))) {
            Files.writeString(committed, expected, StandardCharsets.UTF_8);
            return;
        }
        assertThat(Files.readString(committed, StandardCharsets.UTF_8).replace("\r\n", "\n"))
                .as(RouteTable.RESOURCE + " is stale: run with GATEWAY_ROUTES_EXPORT=true")
                .isEqualTo(expected);
    }

    @Test
    void theLoadedTableHasEveryServiceAndNoPathTwice() {
        Map<String, List<String>> table = RouteTable.load().pathsByService();

        assertThat(table).hasSize(16).containsKeys("auth-service", "order-service", "admin-service");
        assertThat(table.get("auth-service")).contains("/auth/login").doesNotContainAnyElementsOf(KEPT_ON_LEGACY);
        List<String> all = table.values().stream().flatMap(List::stream).toList();
        assertThat(all).doesNotHaveDuplicates().allMatch(path -> path.startsWith("/"));
    }

    @Test
    void noTwoServicesClaimPathsThatCouldMatchTheSameRequest() {
        Map<String, List<String>> table = RouteTable.load().pathsByService();
        List<String> clashes = new ArrayList<>();
        table.forEach((service, paths) -> table.forEach((other, otherPaths) -> {
            if (service.compareTo(other) < 0) {
                for (String path : paths) {
                    for (String otherPath : otherPaths) {
                        if (overlap(path, otherPath)) {
                            clashes.add(service + " " + path + " / " + other + " " + otherPath);
                        }
                    }
                }
            }
        }));
        assertThat(clashes).isEmpty();
    }

    @Test
    void aTableThatIsNotAMapIsRefused() {
        InputStream list = new ByteArrayInputStream("- /api/cart\n".getBytes(StandardCharsets.UTF_8));
        assertThatIllegalStateException()
                .isThrownBy(() -> RouteTable.parse(list))
                .withMessageContaining("must map each service");
    }

    /** True when some request path matches both: same segment count, and each segment equal or a variable. */
    static boolean overlap(String left, String right) {
        String[] a = left.split("/", -1);
        String[] b = right.split("/", -1);
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!a[i].equals(b[i]) && !isVariable(a[i]) && !isVariable(b[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean isVariable(String segment) {
        return segment.startsWith("{") && segment.endsWith("}");
    }

    private static Map<String, List<String>> contractPaths(Path directory) throws IOException {
        Map<String, List<String>> table = new TreeMap<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".yaml")).sorted().toList()) {
                String service = file.getFileName().toString().replaceFirst("\\.yaml$", "");
                Map<?, ?> document = new Yaml(new SafeConstructor(new LoaderOptions()))
                        .load(Files.readString(file, StandardCharsets.UTF_8));
                Object paths = document.get("paths");
                List<String> owned = paths instanceof Map<?, ?> map
                        ? map.keySet().stream().map(String::valueOf).filter(p -> !KEPT_ON_LEGACY.contains(p))
                                .sorted().toList()
                        : List.of();
                table.put(service, owned);
            }
        }
        return table;
    }

    private static String render(Map<String, List<String>> table) {
        StringBuilder out = new StringBuilder(HEADER);
        table.forEach((service, paths) -> {
            out.append(service).append(":\n");
            paths.forEach(path -> out.append("  - \"").append(path).append("\"\n"));
        });
        return out.toString();
    }

    private static Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts").resolve("openapi"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root (contracts/openapi)");
        }
        return directory;
    }
}
