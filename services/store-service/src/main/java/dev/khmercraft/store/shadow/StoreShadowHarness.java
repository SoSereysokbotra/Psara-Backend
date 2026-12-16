package dev.khmercraft.store.shadow;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.store.service.CatalogClient;
import dev.khmercraft.store.service.CatalogClient.CatalogProduct;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Sends the same reads to the legacy API and to this service and reports how often they disagree
 * (PHASE-P3 §6, spec §10.6). Run it after the migration, against the database the migration filled and
 * with a catalog-service that holds the products of the same legacy database. The job fails at a
 * mismatch rate of 0.1% or more.
 */
@Component
@Profile("shadow")
@EnableConfigurationProperties(StoreShadowProperties.class)
class StoreShadowHarness implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StoreShadowHarness.class);
    private static final double MAX_MISMATCH_RATE = 0.001;

    private final StoreShadowProperties properties;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CatalogClient catalog;
    private final ServletWebServerApplicationContext server;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    StoreShadowHarness(StoreShadowProperties properties, JdbcTemplate jdbc, ObjectMapper json, CatalogClient catalog,
            ServletWebServerApplicationContext server) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.json = json;
        this.catalog = catalog;
        this.server = server;
    }

    record Mismatch(String path, List<String> differences) {
    }

    /** {@code accepted} counts the reads each accepted difference was applied to, by its reason. */
    record Report(Instant finishedAt, int reads, Map<String, Integer> readsByKind, int mismatches, double mismatchRate,
            Map<String, Integer> accepted, List<Mismatch> details) {
    }

    @Override
    public void run(ApplicationArguments args) throws IOException, InterruptedException {
        Report report = compare();
        Path file = Path.of(properties.reportFile()).toAbsolutePath();
        Files.createDirectories(file.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), report);
        log.info("Store shadow comparison: {} reads, {} mismatches, rate={}, report={}",
                report.reads(), report.mismatches(), report.mismatchRate(), file);
        if (report.mismatchRate() >= MAX_MISMATCH_RATE) {
            throw new IllegalStateException("store-service disagrees with the legacy API, see " + file);
        }
    }

    private Report compare() throws IOException, InterruptedException {
        String baseUrl = "http://localhost:" + server.getWebServer().getPort();
        Set<UUID> published = catalog.products(jdbc.queryForList(
                        "SELECT DISTINCT product_id FROM store_collection_products", UUID.class)).stream()
                .filter(CatalogProduct::isPublished).map(CatalogProduct::id).collect(Collectors.toSet());
        ShadowComparator comparator = new ShadowComparator(published);
        Map<String, Integer> readsByKind = new TreeMap<>();
        Map<String, Integer> accepted = new TreeMap<>();
        List<Mismatch> mismatches = new ArrayList<>();
        List<ShadowCase> cases = ShadowCorpus.from(jdbc);
        for (ShadowCase read : cases) {
            readsByKind.merge(read.kind().name(), 1, Integer::sum);
            ShadowComparator.Result result = comparator.compare(read,
                    get(properties.legacyBaseUrl() + read.legacyPath()), get(baseUrl + read.storePath()));
            result.accepted().forEach(difference -> accepted.merge(difference.reason(), 1, Integer::sum));
            if (!result.matches()) {
                mismatches.add(new Mismatch(read.storePath(), result.differences()));
            }
        }
        return new Report(Instant.now(), cases.size(), readsByKind, mismatches.size(),
                (double) mismatches.size() / cases.size(), accepted, mismatches);
    }

    private ShadowComparator.Answer get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        return new ShadowComparator.Answer(response.statusCode(), json.readTree(response.body()));
    }
}
