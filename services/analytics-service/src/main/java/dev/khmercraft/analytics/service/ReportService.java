package dev.khmercraft.analytics.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.domain.ReportFormat;
import dev.khmercraft.analytics.domain.ReportType;
import dev.khmercraft.analytics.service.ReportQueries.Report;
import dev.khmercraft.analytics.service.ReportSigner.SignedLink;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Admin reports (P12-T10, §20.13, Q-121): a JSON report is answered at once; a CSV export becomes a
 * {@code report_jobs} row that {@link ReportWorker} fills, and its file is fetched through a signed link.
 */
// TODO(decision): Q-121 — CSV and JSON only; files are kept in report_files and served through a 15-minute signed link
// until an object store exists.
@Service
public class ReportService {

    public static final String DOWNLOAD_BASE = "/api/v1/admin/reports";

    /** A validated request. */
    public record ReportRequest(ReportType type, DateRange range, ReportFormat format) {
    }

    /** Either the report itself or the job that will produce it. */
    public record Answer(Report report, UUID jobId) {
    }

    public record JobView(UUID jobId, String type, String status, LocalDate from, LocalDate to, String format,
            String error, Instant createdAt, Instant completedAt, String downloadUrl, Instant downloadExpiresAt) {
    }

    public record FileContent(String fileName, String contentType, byte[] content) {
    }

    private final JdbcTemplate jdbc;
    private final ReportQueries queries;
    private final ReportSigner signer;
    private final IdGenerator ids;
    private final ObjectMapper json;
    private final Clock clock;

    public ReportService(JdbcTemplate jdbc, ReportQueries queries, ReportSigner signer, IdGenerator ids, ObjectMapper json,
            Clock clock) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.signer = signer;
        this.ids = ids;
        this.json = json;
        this.clock = clock;
    }

    public ReportRequest validate(String type, String from, String to, String format, ReportFormat defaultFormat) {
        ReportType reportType = ReportType.parse(type).orElseThrow(() -> invalid("type",
                "must be one of sales, sellers, products, growth"));
        ReportFormat reportFormat = ReportFormat.parse(format, defaultFormat).orElseThrow(() -> invalid("format",
                "must be json or csv"));
        DateRange range = DateRange.parse(from, to, LocalDate.ofInstant(clock.instant(), DateRange.MARKET_ZONE));
        return new ReportRequest(reportType, range, reportFormat);
    }

    /** §20.13 {@code GET /api/admin/reports}: JSON now, CSV as a job (202). */
    public Answer answer(UUID callerId, ReportRequest request) {
        if (request.format() == ReportFormat.JSON) {
            return new Answer(queries.build(request.type(), request.range()), null);
        }
        return new Answer(null, enqueue(callerId, request));
    }

    public UUID enqueue(UUID callerId, ReportRequest request) {
        UUID jobId = ids.nextId();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("from", request.range().from().toString());
        params.put("to", request.range().to().toString());
        params.put("format", request.format().name());
        jdbc.update("""
                INSERT INTO report_jobs (id, type, params, status, requested_by, created_at)
                VALUES (?, ?, ?::jsonb, 'PENDING', ?, ?)""",
                jobId, request.type().name(), write(params), callerId, Timestamp.from(clock.instant()));
        return jobId;
    }

    public JobView job(UUID jobId) {
        List<JobView> found = jdbc.query("""
                SELECT id, type, status, params->>'from' AS from_day, params->>'to' AS to_day, params->>'format' AS format,
                       error, created_at, completed_at FROM report_jobs WHERE id = ?""",
                (rs, n) -> {
                    boolean done = "DONE".equals(rs.getString("status"));
                    SignedLink link = done ? signer.link(DOWNLOAD_BASE, jobId) : null;
                    Timestamp completed = rs.getTimestamp("completed_at");
                    return new JobView(jobId, rs.getString("type"), rs.getString("status"),
                            LocalDate.parse(rs.getString("from_day")), LocalDate.parse(rs.getString("to_day")),
                            rs.getString("format"), rs.getString("error"), rs.getTimestamp("created_at").toInstant(),
                            completed == null ? null : completed.toInstant(), link == null ? null : link.path(),
                            link == null ? null : link.expiresAt());
                }, jobId);
        if (found.isEmpty()) {
            throw new PlatformException(ErrorCode.NOT_FOUND, "Report not found");
        }
        return found.get(0);
    }

    /** The finished file, for a valid signed link only; anything else is 404 so a link reveals nothing. */
    public FileContent download(UUID jobId, Long expires, String signature) {
        if (!signer.valid(jobId, expires, signature)) {
            throw new PlatformException(ErrorCode.NOT_FOUND, "Report not found");
        }
        List<FileContent> files = jdbc.query(
                "SELECT file_name, content_type, content FROM report_files WHERE job_id = ?",
                (rs, n) -> new FileContent(rs.getString("file_name"), rs.getString("content_type"), rs.getBytes("content")),
                jobId);
        if (files.isEmpty()) {
            throw new PlatformException(ErrorCode.NOT_FOUND, "Report not found");
        }
        return files.get(0);
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static PlatformException invalid(String field, String message) {
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid report request", Map.of(field, message));
    }
}
