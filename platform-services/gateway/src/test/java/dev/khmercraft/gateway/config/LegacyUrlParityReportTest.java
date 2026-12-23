package dev.khmercraft.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * P13-T8: Generates and verifies {@code docs/ops/legacy-url-parity.md} from {@code contracts/openapi/*.yaml}, spec §20,
 * and the catalog of routes served by the legacy Express app ({@code D:\khmer-craft-share}). Run with
 * {@code PARITY_REPORT_EXPORT=true} to rewrite the report after any contract or spec update.
 */
class LegacyUrlParityReportTest {

    private static final Pattern EXPRESS_APP_ROUTE = Pattern.compile("app\\.(get|post|put|patch|delete)\\(\\s*'([^']+)'");
    private static final Pattern EXPRESS_ROUTER_ROUTE = Pattern.compile("router\\.(get|post|put|patch|delete)\\(\\s*'([^']+)'", Pattern.DOTALL);
    private static final Pattern SPEC_METHOD = Pattern.compile("^(GET|POST|PUT|PATCH|DELETE)\\b");
    private static final Pattern BACKTICK_TOKEN = Pattern.compile("`([^`]+)`");
    private static final Pattern PATH_VAR = Pattern.compile("\\{[^}]+\\}");
    private static final Pattern COLON_PARAM = Pattern.compile(":([A-Za-z0-9_]+)");

    private static final Map<String, List<String>> LEGACY_MOUNTS = Map.ofEntries(
            Map.entry("auth.routes", List.of("/auth", "/api/auth")),
            Map.entry("catalog.routes", List.of("/api/products")),
            Map.entry("taxonomy.routes", List.of("/api")),
            Map.entry("cart.routes", List.of("/api/cart")),
            Map.entry("orders.routes", List.of("/api/orders")),
            Map.entry("payments.routes", List.of("/api/payments")),
            Map.entry("subscriptions.routes", List.of("/api/subscriptions")),
            Map.entry("reviews.routes", List.of("/api/reviews")),
            Map.entry("sellers.routes", List.of("/api/sellers")),
            Map.entry("store-categories.routes", List.of("/api/store-categories")),
            Map.entry("warehouses.routes", List.of("/api/warehouses")),
            Map.entry("promotions.routes", List.of("/api/promotions")),
            Map.entry("store-collections.routes", List.of("/api/store-collections")),
            Map.entry("share.routes", List.of("/api/share")),
            Map.entry("admin.routes", List.of("/api/admin")),
            Map.entry("payouts.routes", List.of("/api/payouts"))
    );

    /**
     * Canonical list of all 164 (method, path) routes read from {@code D:\khmer-craft-share\apps\api\src\} (read-only).
     * When that local repository is present on disk, {@link #verifyLegacyCatalogAgainstLocalSourceIfPresent} asserts
     * this snapshot still matches the Express source 1:1.
     */
    private static final List<LegacyEntry> LEGACY_EXPRESS_ROUTES = buildLegacyCatalog();

    @Test
    void legacyCatalogMatchesLocalSourceWhenPresent() throws IOException {
        Path legacySrc = Path.of("D:/khmer-craft-share/apps/api/src");
        if (!Files.isDirectory(legacySrc)) {
            return;
        }
        Map<RouteKey, String> liveLegacy = scanLegacyExpressSource(legacySrc);
        Map<RouteKey, String> catalog = new TreeMap<>();
        for (LegacyEntry entry : LEGACY_EXPRESS_ROUTES) {
            catalog.put(RouteKey.of(entry.method(), entry.path()), entry.source());
        }
        assertThat(catalog.keySet())
                .as("Legacy Express snapshot must match D:\\khmer-craft-share\\apps\\api\\src 1:1")
                .isEqualTo(liveLegacy.keySet());
    }

    @Test
    void parityReportMatchesCommittedContractsAndSpec() throws IOException {
        Path root = repositoryRoot();
        String generated = generateReport(root);
        Path committed = root.resolve("docs/ops/legacy-url-parity.md");

        if ("true".equalsIgnoreCase(System.getenv("PARITY_REPORT_EXPORT"))) {
            Files.createDirectories(committed.getParent());
            Files.writeString(committed, generated, StandardCharsets.UTF_8);
            return;
        }
        assertThat(Files.exists(committed))
                .as("docs/ops/legacy-url-parity.md must exist; run with PARITY_REPORT_EXPORT=true")
                .isTrue();
        assertThat(Files.readString(committed, StandardCharsets.UTF_8).replace("\r\n", "\n"))
                .as("docs/ops/legacy-url-parity.md is stale; rerun with PARITY_REPORT_EXPORT=true")
                .isEqualTo(generated);
    }

    private String generateReport(Path root) throws IOException {
        Map<RouteKey, ContractOp> contracts = loadOpenApiContracts(root.resolve("contracts/openapi"));
        Map<RouteKey, SpecEntry> specRoutes = loadSpecSection20(root.resolve("spring-boot-microservices-migration.md"));
        Map<RouteKey, LegacyEntry> legacyMap = new LinkedHashMap<>();
        for (LegacyEntry entry : LEGACY_EXPRESS_ROUTES) {
            legacyMap.put(RouteKey.of(entry.method(), entry.path()), entry);
        }

        Map<RouteKey, String> unionKeys = new TreeMap<>();
        legacyMap.keySet().forEach(k -> unionKeys.put(k, ""));
        specRoutes.keySet().forEach(k -> unionKeys.put(k, ""));

        int legacyCount = legacyMap.size();
        int specCount = specRoutes.size();
        int unionCount = unionKeys.size();
        int matchedCount = 0;
        int missingCount = 0;
        int devOnlyCount = 0;
        int systemCount = 0;
        int missingV1Count = 0;

        Set<RouteKey> matchedOpenApi = new LinkedHashSet<>();
        List<ParityRow> rows = new ArrayList<>();

        for (RouteKey key : unionKeys.keySet()) {
            LegacyEntry leg = legacyMap.get(key);
            SpecEntry spec = specRoutes.get(key);
            String source = leg != null && spec != null ? "Legacy + §20"
                    : leg != null ? "Legacy only" : "§20 only";
            String displayPath = leg != null ? leg.path() : spec.path();
            ContractOp op = contracts.get(key);

            String owner;
            String status;
            String contractPath;
            String v1Twin;
            String notes;

            if (op != null) {
                matchedCount++;
                matchedOpenApi.add(key);
                owner = op.service();
                status = "MATCH";
                contractPath = "`" + op.path() + "`";
                v1Twin = hasV1Twin(key, contracts) ? "YES" : "NO (`ISS-028`)";
                if (!hasV1Twin(key, contracts)) {
                    missingV1Count++;
                }
                notes = explainMatch(op, key, contracts);
            } else if (isMissingBusinessRoute(key)) {
                missingCount++;
                owner = "payout-service (unbuilt)";
                status = "MISSING";
                contractPath = "—";
                v1Twin = "NO (`ISS-027`)";
                notes = "Not in any service contract (`ISS-027`, `Q-127`); gateway leaves on legacy";
            } else if (isDevSimulationRoute(key)) {
                devOnlyCount++;
                owner = key.normalizedPath().contains("/pos/") ? "pos-service" : "payment-service";
                status = "DEV-ONLY";
                contractPath = "— (excluded)";
                v1Twin = key.normalizedPath().contains("/pos/") ? "DEV-ONLY" : "NO";
                notes = "Implemented under `@Profile({\"dev\", \"local\"})` (`404` elsewhere); omitted from OpenAPI by design (`Q-132`)";
            } else {
                systemCount++;
                owner = "gateway / actuator";
                status = "SYSTEM";
                contractPath = "—";
                v1Twin = "N/A";
                notes = explainSystemRoute(key);
            }

            rows.add(new ParityRow(source, key.method(), displayPath, owner, status, contractPath, v1Twin, notes));
        }

        List<ExtraRow> extras = computeExtraOpenApiRows(contracts, matchedOpenApi);

        StringBuilder md = new StringBuilder();
        md.append("# Legacy URL & Spec §20 Parity Report\n\n");
        md.append("> **Task:** P13-T8 · **Generated by:** `platform-services/gateway/.../LegacyUrlParityReportTest.java` (`PARITY_REPORT_EXPORT=true`) · ");
        md.append("**Sources:** `D:\\khmer-craft-share\\apps\\api\\src\\*`, `spring-boot-microservices-migration.md` §20.1–§20.16, `contracts/openapi/*.yaml`\n\n");
        md.append("## 1. Summary\n\n");
        md.append("| Metric | Count |\n");
        md.append("|---|---:|\n");
        md.append("| Legacy Express routes (`D:\\khmer-craft-share`) | ").append(legacyCount).append(" |\n");
        md.append("| Spec §20.1–§20.16 public operations | ").append(specCount).append(" |\n");
        md.append("| Combined unique `(method, path)` targets | ").append(unionCount).append(" |\n");
        md.append("| Exact contract matches (`MATCH`) | ").append(matchedCount).append(" |\n");
        md.append("| Missing business endpoints (`MISSING`) | ").append(missingCount).append(" |\n");
        md.append("| Dev-only simulation endpoints (`DEV-ONLY`) | ").append(devOnlyCount).append(" |\n");
        md.append("| System / docs routes (`SYSTEM`) | ").append(systemCount).append(" |\n");
        md.append("| Matched legacy/§20 routes missing `/api/v1` twin | ").append(missingV1Count).append(" |\n");
        md.append("| Total OpenAPI operations across 16 services | ").append(contracts.size()).append(" |\n");
        md.append("| Extra OpenAPI operations (beyond legacy + §20 tables + direct `/api/v1` twins) | ").append(extras.size()).append(" |\n\n");

        md.append("## 2. Differences & Decisions\n\n");
        md.append("1. **Missing business endpoint (`1` — `ISS-027`):** `GET /api/sellers/my-stores/{storeId}/finance` (§20.7, legacy `sellers.routes.ts`) ")
                .append("is not declared by any service. Gateway leaves it on the legacy upstream (`Q-127`). Owner decides whether `payout-service` builds it.\n");
        md.append("2. **Dev-only simulation endpoints (`2` — `Q-132`):** `POST /api/subscriptions/payments/{paymentId}/simulate` ")
                .append("(`payment-service`, `DevSubscriptionSimulateController`) and `POST /api/sellers/my-stores/{storeId}/pos/khqr/simulate/{tranId}` ")
                .append("(`pos-service`, `DevKhqrSimulateController`, also mounted at `/api/v1/...`) are strictly behind `@Profile({\"dev\", \"local\"})`, ")
                .append("return `404` in `test`/`staging`/`prod`, and are intentionally excluded from `contracts/openapi/*.yaml` ")
                .append("(asserted by `OpenApiContractIT` for `POS-12`).\n");
        md.append("3. **Platform/system routes (`5` — `Q-132`, `Q-131`):** `GET /`, `GET /health`, `GET /ready`, `GET /api-docs`, and `GET /api-docs.json` ")
                .append("from `app.ts` / §20.14 are not in service OpenAPI specs. Liveness/readiness live on Actuator (`/actuator/health/liveness`, ")
                .append("`/actuator/health/readiness`); non-prod docs live at `/v3/api-docs/swagger-config` and `/v3/api-docs/<service>` (`Q-131`); ")
                .append("`GET /` falls through to legacy.\n");
        md.append("4. **Missing `/api/v1` aliases on `media-service` and `payment-service` (`13` legacy/§20 operations + `2` P6 extra payment operations = ")
                .append("`15` paths — `ISS-028`, `Q-130`):** Every other service pairs its legacy paths with `/api/v1` twins (`C-1`, `A-3`). `media-service` (`4` paths) ")
                .append("and `payment-service` (`11` paths, `12` operations) currently expose unversioned paths only.\n");
        md.append("5. **Extra OpenAPI operations (`").append(extras.size())
                .append("` beyond legacy/§20 tables and direct `/api/v1` twins):** Listed in §4 below. Every extra route is backed by an existing phase spec ")
                .append("(`PHASE-P6.md`, `PHASE-P7.md`), security spec (`SECURITY_ARCHITECTURE.md` §13), or open question (`Q-109`, `Q-115`, `Q-120`, `Q-121`, `Q-133`).\n\n");

        md.append("## 3. Full Legacy & Spec §20 Parity Table (").append(unionCount).append(" operations)\n\n");
        md.append("| Source | Method | Legacy / Spec Path | Owning Service | Status | Contract Path | `/api/v1` Twin | Notes |\n");
        md.append("|---|---|---|---|---|---|---|---|\n");
        for (ParityRow row : rows) {
            md.append("| ").append(row.source())
                    .append(" | `").append(row.method()).append("`")
                    .append(" | `").append(row.path()).append("`")
                    .append(" | ").append(row.owner())
                    .append(" | **").append(row.status()).append("**")
                    .append(" | ").append(row.contractPath())
                    .append(" | ").append(row.v1Twin())
                    .append(" | ").append(row.notes()).append(" |\n");
        }

        md.append("\n## 4. Extra OpenAPI Operations Not in Legacy or §20 Tables (").append(extras.size()).append(" operations)\n\n");
        md.append("| Service | Method | OpenAPI Path | Explanation & Reference |\n");
        md.append("|---|---|---|---|\n");
        for (ExtraRow extra : extras) {
            md.append("| ").append(extra.service())
                    .append(" | `").append(extra.method()).append("`")
                    .append(" | `").append(extra.path()).append("`")
                    .append(" | ").append(extra.reason()).append(" |\n");
        }

        return md.toString();
    }

    private static Map<RouteKey, ContractOp> loadOpenApiContracts(Path openApiDir) throws IOException {
        Map<RouteKey, ContractOp> ops = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(openApiDir)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".yaml")).sorted().toList()) {
                String service = file.getFileName().toString().replaceFirst("\\.yaml$", "");
                Map<?, ?> doc = new Yaml(new SafeConstructor(new LoaderOptions()))
                        .load(Files.readString(file, StandardCharsets.UTF_8));
                Object pathsObj = doc.get("paths");
                if (!(pathsObj instanceof Map<?, ?> pathsMap)) {
                    continue;
                }
                for (Map.Entry<?, ?> pathEntry : pathsMap.entrySet()) {
                    String path = String.valueOf(pathEntry.getKey());
                    if (!(pathEntry.getValue() instanceof Map<?, ?> methodsMap)) {
                        continue;
                    }
                    for (Map.Entry<?, ?> methodEntry : methodsMap.entrySet()) {
                        String method = String.valueOf(methodEntry.getKey()).toUpperCase();
                        if (Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS").contains(method)) {
                            RouteKey key = RouteKey.of(method, path);
                            assertThat(ops).doesNotContainKey(key);
                            ops.put(key, new ContractOp(service, method, path));
                        }
                    }
                }
            }
        }
        return ops;
    }

    private static Map<RouteKey, SpecEntry> loadSpecSection20(Path specFile) throws IOException {
        List<String> lines = Files.readAllLines(specFile, StandardCharsets.UTF_8);
        Map<RouteKey, SpecEntry> entries = new LinkedHashMap<>();
        boolean inSection20 = false;
        String currentSection = "";

        for (String line : lines) {
            if (line.startsWith("## 20. ")) {
                inSection20 = true;
                continue;
            }
            if (inSection20 && line.startsWith("## 21.")) {
                break;
            }
            if (!inSection20) {
                continue;
            }
            if (line.startsWith("### 20.17 ")) {
                break;
            }
            if (line.startsWith("### ")) {
                currentSection = line.substring(4).trim();
                continue;
            }
            if (!line.startsWith("|")) {
                continue;
            }
            String[] parts = line.split("\\|", -1);
            if (parts.length < 3) {
                continue;
            }
            String methodCol = parts[1].trim();
            if (!SPEC_METHOD.matcher(methodCol).find()) {
                continue;
            }
            String method = methodCol.split("\\s+")[0].toUpperCase();
            String pathCol = parts[2].trim();
            Matcher bt = BACKTICK_TOKEN.matcher(pathCol);
            List<String> paths = new ArrayList<>();
            while (bt.find()) {
                String candidate = bt.group(1).split("\\s+")[0];
                if (candidate.startsWith("/")) {
                    paths.add(candidate);
                }
            }
            if (paths.isEmpty()) {
                continue;
            }
            String primary = paths.get(0);
            if (currentSection.startsWith("20.1 ") && primary.startsWith("/auth")) {
                entries.put(RouteKey.of(method, primary), new SpecEntry(primary, currentSection));
                entries.put(RouteKey.of(method, "/api" + primary), new SpecEntry("/api" + primary, currentSection));
            } else {
                entries.put(RouteKey.of(method, primary), new SpecEntry(primary, currentSection));
            }
            for (int i = 1; i < paths.size(); i++) {
                String alias = paths.get(i);
                entries.put(RouteKey.of(method, alias), new SpecEntry(alias, currentSection + " (alias)"));
            }
        }

        // §20.11 prose adds three admin/buyer support endpoints below its table.
        entries.put(RouteKey.of("GET", "/api/admin/support-cases"),
                new SpecEntry("/api/admin/support-cases", "20.11 Support cases (prose)"));
        entries.put(RouteKey.of("PATCH", "/api/admin/support-cases/:id"),
                new SpecEntry("/api/admin/support-cases/:id", "20.11 Support cases (prose)"));
        entries.put(RouteKey.of("POST", "/api/support-cases"),
                new SpecEntry("/api/support-cases", "20.11 Support cases (prose)"));
        return entries;
    }

    private static Map<RouteKey, String> scanLegacyExpressSource(Path legacySrc) throws IOException {
        Map<RouteKey, String> found = new TreeMap<>();
        String appTs = Files.readString(legacySrc.resolve("app.ts"), StandardCharsets.UTF_8);
        Matcher appM = EXPRESS_APP_ROUTE.matcher(appTs);
        while (appM.find()) {
            found.put(RouteKey.of(appM.group(1).toUpperCase(), appM.group(2)), "app.ts");
        }
        if (appTs.contains("'/api-docs'")) {
            found.put(RouteKey.of("GET", "/api-docs"), "app.ts");
        }
        try (Stream<Path> walk = Files.walk(legacySrc.resolve("modules"))) {
            for (Path file : walk.filter(f -> f.getFileName().toString().endsWith(".routes.ts")).sorted().toList()) {
                String base = file.getFileName().toString().replaceFirst("\\.ts$", "");
                List<String> prefixes = LEGACY_MOUNTS.get(base);
                assertThat(prefixes).as("Mount config missing for " + base).isNotNull();
                String body = Files.readString(file, StandardCharsets.UTF_8);
                Matcher rm = EXPRESS_ROUTER_ROUTE.matcher(body);
                while (rm.find()) {
                    String method = rm.group(1).toUpperCase();
                    String sub = rm.group(2);
                    for (String prefix : prefixes) {
                        String full = "/".equals(sub) ? prefix : prefix + sub;
                        found.put(RouteKey.of(method, full), base);
                    }
                }
            }
        }
        return found;
    }

    private static boolean hasV1Twin(RouteKey key, Map<RouteKey, ContractOp> contracts) {
        String norm = key.normalizedPath();
        if (norm.startsWith("/api/v1/")) {
            return true;
        }
        if (norm.startsWith("/api/")) {
            return contracts.containsKey(new RouteKey(key.method(), "/api/v1/" + norm.substring("/api/".length())));
        }
        if (norm.startsWith("/auth")) {
            return contracts.containsKey(new RouteKey(key.method(), "/api/v1" + norm));
        }
        return false;
    }

    private static boolean isMissingBusinessRoute(RouteKey key) {
        return "GET".equals(key.method()) && "/api/sellers/my-stores/{}/finance".equals(key.normalizedPath());
    }

    private static boolean isDevSimulationRoute(RouteKey key) {
        return "POST".equals(key.method()) && key.normalizedPath().contains("/simulate");
    }

    private static String explainMatch(ContractOp op, RouteKey key, Map<RouteKey, ContractOp> contracts) {
        if ("/.well-known/jwks.json".equals(op.path())) {
            return "P1-T10 JWKS kept on legacy upstream until identity cutover (`Q-127`)";
        }
        if (key.normalizedPath().equals("/api/notifications/read-all")) {
            return "§20.16 (`POST` overrides §5.10 prose `PATCH`, `NOTIF-3`, `Q-116`)";
        }
        if (!hasV1Twin(key, contracts)) {
            return op.service().equals("media-service") || op.service().equals("payment-service")
                    ? "No `/api/v1` alias (`ISS-028`, `Q-130`)"
                    : "Matched";
        }
        return "Matched";
    }

    private static String explainSystemRoute(RouteKey key) {
        return switch (key.normalizedPath()) {
            case "/" -> "Unrouted at gateway (falls through to legacy, `Q-132`)";
            case "/health" -> "Replaced by Actuator `/actuator/health/liveness` (`Q-132`)";
            case "/ready" -> "Replaced by Actuator `/actuator/health/readiness` (`Q-132`)";
            case "/api-docs" -> "Replaced in non-prod by gateway `/v3/api-docs/swagger-config` (`Q-131`, `Q-132`)";
            case "/api-docs.json" -> "Replaced in non-prod by `/v3/api-docs/<service>` (`Q-131`, `Q-132`)";
            default -> "Platform route (`Q-132`)";
        };
    }

    private static List<ExtraRow> computeExtraOpenApiRows(
            Map<RouteKey, ContractOp> contracts,
            Set<RouteKey> matchedOpenApi
    ) {
        List<ExtraRow> extras = new ArrayList<>();
        for (Map.Entry<RouteKey, ContractOp> entry : contracts.entrySet()) {
            RouteKey key = entry.getKey();
            ContractOp op = entry.getValue();
            if (matchedOpenApi.contains(key)) {
                continue;
            }
            if (isV1TwinOfMatched(key, matchedOpenApi)) {
                continue;
            }
            extras.add(new ExtraRow(op.service(), op.method(), op.path(), explainExtra(op)));
        }
        extras.sort((a, b) -> {
            int c = a.service().compareTo(b.service());
            if (c != 0) {
                return c;
            }
            c = a.path().compareTo(b.path());
            return c != 0 ? c : a.method().compareTo(b.method());
        });
        return extras;
    }

    private static boolean isV1TwinOfMatched(RouteKey key, Set<RouteKey> matchedOpenApi) {
        String norm = key.normalizedPath();
        if (!norm.startsWith("/api/v1/")) {
            return false;
        }
        String rest = norm.substring("/api/v1/".length());
        return matchedOpenApi.contains(new RouteKey(key.method(), "/api/" + rest))
                || matchedOpenApi.contains(new RouteKey(key.method(), "/" + rest));
    }

    private static String explainExtra(ContractOp op) {
        return switch (op.path()) {
            case "/.well-known/jwks.json" -> "RS256 public JWKS for token bridge (`P1-T10`, `SECURITY_ARCHITECTURE.md` §13, `Q-127`)";
            case "/auth/me" -> "Dual-prefix twin of `PATCH /api/auth/me` from §20.16 (`§20.1` both-prefix convention)";
            case "/api/products/{id}/stock", "/api/v1/products/{id}/stock" -> "Catalog stock adjustment from `PHASE-P7.md` §2.2 (`Q-133`)";
            case "/api/admin/products/{id}/status", "/api/v1/admin/products/{id}/status" -> "Admin product status transition from `PHASE-P7.md` §2.2 (`Q-133`)";
            case "/api/payments/{paymentId}" -> "Payment lookup by id from `PHASE-P6.md` §2 (`Q-133`; no `/api/v1` alias `ISS-028`)";
            case "/api/payments/{paymentId}/refund" -> "Admin/system refund endpoint from `PHASE-P6.md` §2 / `P6-T9` (`Q-133`; no `/api/v1` alias `ISS-028`)";
            case "/api/notifications/preferences", "/api/v1/notifications/preferences" -> "Added at owner's request in S079 (`P12-T5`, §5.10, `Q-115`)";
            case "/api/admin/reports/{jobId}", "/api/v1/admin/reports/{jobId}",
                 "/api/admin/reports/{jobId}/download", "/api/v1/admin/reports/{jobId}/download",
                 "/api/v1/admin/reports" -> "Async admin report workflow from §5.15 / `ANA-6` (`Q-121`, `API_CONTRACT_STRATEGY.md` §5)";
            case "/api/v1/admin/analytics" -> "Admin analytics overview from §5.15 / `ANA-5` (`Q-120`, `API_CONTRACT_STRATEGY.md` §5)";
            case "/api/admin/support-cases/{caseId}/reply",
                 "/api/v1/admin/support-cases/{caseId}/reply" -> "Admin reply action on support cases (`P12-T1`, `Q-109`, `API_CONTRACT_STRATEGY.md` §5)";
            default -> "Documented contract extension";
        };
    }

    private static Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts").resolve("openapi"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root");
        }
        return directory;
    }

    private record RouteKey(String method, String normalizedPath) implements Comparable<RouteKey> {
        static RouteKey of(String method, String rawPath) {
            String withBraces = COLON_PARAM.matcher(rawPath).replaceAll("{$1}");
            String norm = PATH_VAR.matcher(withBraces).replaceAll("{}");
            return new RouteKey(method.toUpperCase(), norm);
        }

        @Override
        public int compareTo(RouteKey other) {
            int p = this.normalizedPath.compareTo(other.normalizedPath);
            return p != 0 ? p : this.method.compareTo(other.method);
        }
    }

    private record ContractOp(String service, String method, String path) {
    }

    private record SpecEntry(String path, String section) {
    }

    private record LegacyEntry(String method, String path, String source) {
    }

    private record ParityRow(
            String source,
            String method,
            String path,
            String owner,
            String status,
            String contractPath,
            String v1Twin,
            String notes
    ) {
    }

    private record ExtraRow(String service, String method, String path, String reason) {
    }

    private static List<LegacyEntry> buildLegacyCatalog() {
        List<LegacyEntry> list = new ArrayList<>();
        // app.ts system/docs
        add(list, "app.ts", "GET", "/", "/health", "/ready", "/api-docs", "/api-docs.json");
        // auth.routes (/auth & /api/auth)
        for (String p : List.of("/auth", "/api/auth")) {
            add(list, "auth.routes", "POST",
                    p + "/register", p + "/register-seller", p + "/verify-email", p + "/resend-code",
                    p + "/login", p + "/refresh", p + "/logout", p + "/forgot-password", p + "/reset-password");
            add(list, "auth.routes", "GET",
                    p + "/google", p + "/google/callback", p + "/telegram", p + "/telegram/callback", p + "/me");
            add(list, "auth.routes", "PATCH", p + "/change-password");
        }
        // catalog.routes + taxonomy.routes
        add(list, "catalog.routes", "GET",
                "/api/products", "/api/products/mine", "/api/products/:id/image",
                "/api/products/:id", "/api/products/:id/reviews");
        add(list, "catalog.routes", "POST", "/api/products");
        add(list, "catalog.routes", "PATCH", "/api/products/:id");
        add(list, "catalog.routes", "DELETE", "/api/products/:id");
        add(list, "taxonomy.routes", "GET", "/api/categories", "/api/sellers");
        // cart.routes
        add(list, "cart.routes", "GET", "/api/cart");
        add(list, "cart.routes", "POST", "/api/cart/items");
        add(list, "cart.routes", "PATCH", "/api/cart/items/:itemId");
        add(list, "cart.routes", "DELETE", "/api/cart/items/:itemId", "/api/cart/clear");
        // orders.routes
        add(list, "orders.routes", "POST", "/api/orders");
        add(list, "orders.routes", "GET", "/api/orders/my-orders", "/api/orders/seller", "/api/orders/:id");
        add(list, "orders.routes", "PATCH", "/api/orders/:id/status");
        // payments.routes
        add(list, "payments.routes", "POST", "/api/payments/aba-payway/checkout", "/api/payments/aba-payway/callback");
        add(list, "payments.routes", "GET", "/api/payments/aba-payway/status/:orderId");
        // subscriptions.routes
        add(list, "subscriptions.routes", "POST",
                "/api/subscriptions/checkout", "/api/subscriptions/upgrade", "/api/subscriptions/payments/:paymentId/simulate");
        add(list, "subscriptions.routes", "GET",
                "/api/subscriptions/payments/:paymentId/status", "/api/subscriptions/:storeId", "/api/subscriptions/:storeId/payments");
        // reviews.routes
        add(list, "reviews.routes", "POST", "/api/reviews");
        // sellers.routes
        add(list, "sellers.routes", "GET",
                "/api/sellers/stores", "/api/sellers/stores/:storeId",
                "/api/sellers/my-stores", "/api/sellers/my-stores/:storeId",
                "/api/sellers/my-stores/:storeId/orders", "/api/sellers/my-stores/:storeId/reviews",
                "/api/sellers/my-stores/:storeId/customers", "/api/sellers/my-stores/:storeId/customers/:customerId",
                "/api/sellers/my-stores/:storeId/pos/registers", "/api/sellers/my-stores/:storeId/pos/shift",
                "/api/sellers/my-stores/:storeId/pos/shifts", "/api/sellers/my-stores/:storeId/pos/orders",
                "/api/sellers/my-stores/:storeId/pos/refunds", "/api/sellers/my-stores/:storeId/pos/reports",
                "/api/sellers/my-stores/:storeId/pos/khqr/settings", "/api/sellers/my-stores/:storeId/pos/khqr/check/:tranId",
                "/api/sellers/my-stores/:storeId/promotions", "/api/sellers/my-stores/:storeId/support-cases",
                "/api/sellers/my-stores/:storeId/finance", "/api/sellers/my-stores/:storeId/notifications",
                "/api/sellers/my-stores/:storeId/analytics", "/api/sellers/apply");
        add(list, "sellers.routes", "POST",
                "/api/sellers/my-stores",
                "/api/sellers/my-stores/:storeId/reviews/:reviewId/reply", "/api/sellers/my-stores/:storeId/reviews/:reviewId/flag",
                "/api/sellers/my-stores/:storeId/pos/registers",
                "/api/sellers/my-stores/:storeId/pos/shift/open", "/api/sellers/my-stores/:storeId/pos/shift/close",
                "/api/sellers/my-stores/:storeId/pos/shift/cash-movement",
                "/api/sellers/my-stores/:storeId/pos/orders", "/api/sellers/my-stores/:storeId/pos/orders/:orderId/refund",
                "/api/sellers/my-stores/:storeId/pos/orders/:orderId/void",
                "/api/sellers/my-stores/:storeId/pos/khqr/generate", "/api/sellers/my-stores/:storeId/pos/khqr/simulate/:tranId",
                "/api/sellers/my-stores/:storeId/promotions",
                "/api/sellers/my-stores/:storeId/support-cases", "/api/sellers/my-stores/:storeId/support-cases/:caseId/reply",
                "/api/sellers/apply");
        add(list, "sellers.routes", "PUT",
                "/api/sellers/my-stores/:storeId/profile", "/api/sellers/my-stores/:storeId/pos/khqr/settings");
        add(list, "sellers.routes", "PATCH",
                "/api/sellers/my-stores/:storeId/pos/registers/:registerId", "/api/sellers/apply/:applicationId");
        add(list, "sellers.routes", "DELETE", "/api/sellers/my-stores/:storeId/promotions/:promotionId");
        // store-categories.routes
        add(list, "store-categories.routes", "GET",
                "/api/store-categories/stores/:storeId", "/api/store-categories/my-stores/:storeId");
        add(list, "store-categories.routes", "POST",
                "/api/store-categories/my-stores/:storeId", "/api/store-categories/my-stores/:storeId/:categoryId/subcategories");
        add(list, "store-categories.routes", "PATCH",
                "/api/store-categories/my-stores/:storeId/reorder", "/api/store-categories/my-stores/:storeId/:categoryId",
                "/api/store-categories/my-stores/:storeId/:categoryId/subcategories/reorder",
                "/api/store-categories/my-stores/:storeId/:categoryId/subcategories/:subcategoryId");
        add(list, "store-categories.routes", "DELETE",
                "/api/store-categories/my-stores/:storeId/:categoryId",
                "/api/store-categories/my-stores/:storeId/:categoryId/subcategories/:subcategoryId");
        // warehouses.routes
        add(list, "warehouses.routes", "GET", "/api/warehouses/my-stores/:storeId");
        add(list, "warehouses.routes", "POST", "/api/warehouses/my-stores/:storeId");
        add(list, "warehouses.routes", "PATCH", "/api/warehouses/my-stores/:storeId/:warehouseId");
        add(list, "warehouses.routes", "DELETE", "/api/warehouses/my-stores/:storeId/:warehouseId");
        // promotions.routes
        add(list, "promotions.routes", "GET",
                "/api/promotions/active", "/api/promotions/campaigns",
                "/api/promotions/slides/my", "/api/promotions/admin/slides");
        add(list, "promotions.routes", "POST",
                "/api/promotions/slides/apply", "/api/promotions/slides/:id/submit", "/api/promotions/slides/:id/pay",
                "/api/promotions/campaigns", "/api/promotions/admin/slides");
        add(list, "promotions.routes", "PATCH",
                "/api/promotions/slides/:id", "/api/promotions/campaigns/:id",
                "/api/promotions/admin/slides/:id/review", "/api/promotions/admin/slides/:id",
                "/api/promotions/admin/slides/:id/status");
        add(list, "promotions.routes", "PUT", "/api/promotions/admin/slides/reorder");
        add(list, "promotions.routes", "DELETE", "/api/promotions/slides/:id", "/api/promotions/admin/slides/:id");
        // store-collections.routes
        add(list, "store-collections.routes", "GET",
                "/api/store-collections/stores/:storeId",
                "/api/store-collections/stores/:storeId/:collectionId",
                "/api/store-collections/my-stores/:storeId");
        add(list, "store-collections.routes", "POST", "/api/store-collections/my-stores/:storeId");
        add(list, "store-collections.routes", "PATCH", "/api/store-collections/my-stores/:storeId/:collectionId");
        add(list, "store-collections.routes", "DELETE", "/api/store-collections/my-stores/:storeId/:collectionId");
        // share.routes
        add(list, "share.routes", "GET", "/api/share/product/:id", "/api/share/store/:idOrSlug");
        // admin.routes
        add(list, "admin.routes", "GET",
                "/api/admin/overview", "/api/admin/sellers", "/api/admin/subscription-payments");
        add(list, "admin.routes", "PATCH", "/api/admin/users/:userId/status");
        // payouts.routes
        add(list, "payouts.routes", "GET",
                "/api/payouts/settings", "/api/payouts/my-stores/:storeId",
                "/api/payouts/admin/balances", "/api/payouts/admin/accounts",
                "/api/payouts/admin/payouts", "/api/payouts/:payoutId");
        add(list, "payouts.routes", "PUT",
                "/api/payouts/my-stores/:storeId/account", "/api/payouts/admin/settings");
        add(list, "payouts.routes", "PATCH", "/api/payouts/admin/accounts/:accountId");
        add(list, "payouts.routes", "POST",
                "/api/payouts/admin/payouts", "/api/payouts/admin/payouts/run-due",
                "/api/payouts/admin/payouts/:payoutId/paid", "/api/payouts/admin/payouts/:payoutId/cancel");
        return List.copyOf(list);
    }

    private static void add(List<LegacyEntry> list, String source, String method, String... paths) {
        for (String path : paths) {
            list.add(new LegacyEntry(method, path, source));
        }
    }
}
