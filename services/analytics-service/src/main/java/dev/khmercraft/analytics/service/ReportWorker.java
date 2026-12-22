package dev.khmercraft.analytics.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.analytics.domain.Csv;
import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.domain.ReportFormat;
import dev.khmercraft.analytics.domain.ReportType;
import dev.khmercraft.analytics.service.ReportQueries.Report;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fills pending report jobs (P12-T10, Q-121). A job is claimed with {@code SKIP LOCKED}, built and stored in one
 * transaction, so a crash leaves it PENDING for the next run; a build failure marks it FAILED.
 */
@Service
public class ReportWorker {

    private static final int JOBS_PER_RUN = 5;
    private static final Logger log = LoggerFactory.getLogger(ReportWorker.class);

    private record Job(UUID id, ReportType type, DateRange range, ReportFormat format) {
    }

    private final JdbcTemplate jdbc;
    private final ReportQueries queries;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public ReportWorker(JdbcTemplate jdbc, ReportQueries queries, ObjectMapper json,
            Clock clock, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.json = json;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${khmercraft.analytics.reports.interval:5s}",
            initialDelayString = "${khmercraft.analytics.reports.interval:5s}")
    public void run() {
        runPending();
    }

    /** Builds up to five pending jobs; answers how many were taken. */
    public int runPending() {
        int taken = 0;
        while (taken < JOBS_PER_RUN && runOne()) {
            taken++;
        }
        return taken;
    }

    private boolean runOne() {
        UUID[] failedJob = new UUID[1];
        try {
            Boolean took = transactions.execute(tx -> {
                List<Job> jobs = jdbc.query("""
                        SELECT id, type, params->>'from' AS from_day, params->>'to' AS to_day, params->>'format' AS format
                        FROM report_jobs WHERE status = 'PENDING' ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED""",
                        (rs, n) -> new Job(rs.getObject("id", UUID.class), ReportType.valueOf(rs.getString("type")),
                                new DateRange(LocalDate.parse(rs.getString("from_day")), LocalDate.parse(rs.getString("to_day"))),
                                ReportFormat.valueOf(rs.getString("format"))));
                if (jobs.isEmpty()) {
                    return false;
                }
                Job job = jobs.get(0);
                failedJob[0] = job.id();
                jdbc.update("UPDATE report_jobs SET status = 'RUNNING' WHERE id = ?", job.id());
                store(job, queries.build(job.type(), job.range()));
                return true;
            });
            return Boolean.TRUE.equals(took);
        } catch (RuntimeException failed) {
            if (failedJob[0] == null) {
                throw failed;
            }
            log.warn("report job {} failed: {}", failedJob[0], failed.toString());
            jdbc.update("UPDATE report_jobs SET status = 'FAILED', error = ?, completed_at = ? WHERE id = ? AND status = 'PENDING'",
                    "The report could not be built", Timestamp.from(clock.instant()), failedJob[0]);
            return true;
        }
    }

    private void store(Job job, Report report) {
        boolean csv = job.format() == ReportFormat.CSV;
        byte[] content = (csv ? Csv.render(report.columns(), report.rows()) : asJson(report)).getBytes(StandardCharsets.UTF_8);
        String fileName = job.type().fileStem() + "-" + job.range().from() + "-" + job.range().to() + (csv ? ".csv" : ".json");
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO report_files (job_id, file_name, content_type, content, created_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (job_id) DO UPDATE SET file_name = EXCLUDED.file_name, content_type = EXCLUDED.content_type,
                    content = EXCLUDED.content, created_at = EXCLUDED.created_at""",
                job.id(), fileName, csv ? "text/csv; charset=utf-8" : "application/json", content, now);
        jdbc.update("UPDATE report_jobs SET status = 'DONE', file_url = ?, completed_at = ? WHERE id = ?",
                ReportService.DOWNLOAD_BASE + "/" + job.id() + "/download", now, job.id());
    }

    private String asJson(Report report) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", report.type().fileStem());
        body.put("from", report.range().from().toString());
        body.put("to", report.range().to().toString());
        body.put("columns", report.columns());
        body.put("rows", report.rows());
        try {
            return json.writeValueAsString(body);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
