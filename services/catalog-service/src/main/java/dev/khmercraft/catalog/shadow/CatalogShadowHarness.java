package dev.khmercraft.catalog.shadow;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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
 * (P2-T14, spec §10.6). Run it after the migration, against the database the migration filled. The
 * job fails at a mismatch rate of 0.1% or more.
 */
@Component
@Profile("shadow")
@EnableConfigurationProperties(CatalogShadowProperties.class)
class CatalogShadowHarness implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CatalogShadowHarness.class);
    private static final double MAX_MISMATCH_RATE = 0.001;

    private final CatalogShadowProperties properties;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ServletWebServerApplicationContext server;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    CatalogShadowHarness(CatalogShadowProperties properties, JdbcTemplate jdbc, ObjectMapper json,
            ServletWebServerApplicationContext server) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.json = json;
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
        log.info("Catalog shadow comparison: {} reads, {} mismatches, rate={}, report={}",
                report.reads(), report.mismatches(), report.mismatchRate(), file);
        if (report.mismatchRate() >= MAX_MISMATCH_RATE) {
            throw new IllegalStateException("The catalog disagrees with the legacy API, see " + file);
        }
    }

    private Report compare() throws IOException, InterruptedException {
        String catalogBaseUrl = "http://localhost:" + server.getWebServer().getPort();
        Set<String> unpublished = new HashSet<>(
                jdbc.queryForList("SELECT slug FROM products WHERE status <> 'ACTIVE' "
                        + "UNION ALL SELECT id::text FROM products WHERE status <> 'ACTIVE'", String.class));
        ShadowComparator comparator = new ShadowComparator(json, unpublished);
        Map<String, Integer> readsByKind = new TreeMap<>();
        Map<String, Integer> accepted = new TreeMap<>();
        List<Mismatch> mismatches = new ArrayList<>();
        List<ShadowCase> cases = ShadowCorpus.from(jdbc);
        for (ShadowCase read : cases) {
            readsByKind.merge(read.kind().name(), 1, Integer::sum);
            ShadowComparator.Result result = comparator.compare(read,
                    get(properties.legacyBaseUrl() + read.legacyPath()), get(catalogBaseUrl + read.catalogPath()));
            result.accepted().forEach(difference -> accepted.merge(difference.reason(), 1, Integer::sum));
            if (!result.matches()) {
                mismatches.add(new Mismatch(read.catalogPath(), result.differences()));
            }
        }
        return new Report(Instant.now(), cases.size(), readsByKind, mismatches.size(),
                (double) mismatches.size() / cases.size(), accepted, mismatches);
    }

    private ShadowResponse get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        return new ShadowResponse(response.statusCode(), response.body());
    }
}
