package dev.khmercraft.analytics.api;

import dev.khmercraft.analytics.domain.ReportFormat;
import dev.khmercraft.analytics.service.AdminAnalyticsService;
import dev.khmercraft.analytics.service.AdminAnalyticsService.Overview;
import dev.khmercraft.analytics.service.ReportQueries.Report;
import dev.khmercraft.analytics.service.ReportService;
import dev.khmercraft.analytics.service.ReportService.Answer;
import dev.khmercraft.analytics.service.ReportService.FileContent;
import dev.khmercraft.analytics.service.ReportService.JobView;
import dev.khmercraft.analytics.service.ReportService.ReportRequest;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The admin overview and reports (P12-T9, P12-T10, §5.15, §20.13). Admin only, except a signed download link. */
@Tag(name = "Admin analytics")
@RestController
public class AdminAnalyticsController {

    private final AdminAnalyticsService overview;
    private final ReportService reports;

    public AdminAnalyticsController(AdminAnalyticsService overview, ReportService reports) {
        this.overview = overview;
        this.reports = reports;
    }

    public record OverviewView(AdminAnalyticsService.Users users, AdminAnalyticsService.Stores stores,
            AdminAnalyticsService.Products products, AdminAnalyticsService.Orders orders, RevenueView revenue) {

        static OverviewView of(Overview o) {
            return new OverviewView(o.users(), o.stores(), o.products(), o.orders(), new RevenueView(
                    MoneyResponse.usd(o.revenue().gross()), MoneyResponse.usd(o.revenue().refunded()),
                    MoneyResponse.usd(o.revenue().net()), MoneyResponse.usd(o.revenue().gross30Days())));
        }
    }

    public record RevenueView(MoneyResponse gross, MoneyResponse refunded, MoneyResponse net, MoneyResponse gross30Days) {
    }

    public record ReportView(String type, LocalDate from, LocalDate to, List<String> columns, List<List<Object>> rows) {

        static ReportView of(Report r) {
            return new ReportView(r.type().fileStem(), r.range().from(), r.range().to(), r.columns(), r.rows());
        }
    }

    public record JobAccepted(UUID jobId) {
    }

    public record CreateReportRequest(String type, String from, String to, String format) {
    }

    @Operation(summary = "Platform overview", description = "Users, stores, products, orders and revenue counted from the "
            + "analytics read model; orders and revenue leave out cancelled and voided orders. Errors: 403 FORBIDDEN.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/api/v1/admin/analytics")
    public OverviewView overview() {
        return OverviewView.of(overview.overview());
    }

    @Operation(summary = "A report", description = "type=sales|sellers|products|growth, from/to market days (30 days by "
            + "default, at most 366), format=json|csv. JSON is answered with 200 and the rows; CSV is an export job, "
            + "answered with 202 {jobId}. Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @ApiResponse(responseCode = "200", description = "The report",
            content = @Content(schema = @Schema(implementation = ReportView.class)))
    @ApiResponse(responseCode = "202", description = "The export job",
            content = @Content(schema = @Schema(implementation = JobAccepted.class)))
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping({"/api/admin/reports", "/api/v1/admin/reports"})
    public ResponseEntity<Object> report(@Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) String type, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) String format) {
        ReportRequest request = reports.validate(type, from, to, format, ReportFormat.JSON);
        Answer answer = reports.answer(caller.id(), request);
        if (answer.report() != null) {
            return ResponseEntity.ok(ReportView.of(answer.report()));
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new JobAccepted(answer.jobId()));
    }

    @Operation(summary = "Start a report export", description = "Body {type, from, to, format}; format is csv by default. "
            + "Errors: 403 FORBIDDEN, 422 VALIDATION_ERROR.")
    @ApiResponse(responseCode = "202", description = "The export job",
            content = @Content(schema = @Schema(implementation = JobAccepted.class)))
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/v1/admin/reports")
    public ResponseEntity<JobAccepted> create(@Parameter(hidden = true) CurrentUser caller,
            @RequestBody CreateReportRequest body) {
        ReportRequest request = reports.validate(body.type(), body.from(), body.to(), body.format(), ReportFormat.CSV);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new JobAccepted(reports.enqueue(caller.id(), request)));
    }

    @Operation(summary = "A report job", description = "PENDING, RUNNING, DONE or FAILED; a DONE job carries a download "
            + "link valid for 15 minutes. Errors: 403 FORBIDDEN, 404 NOT_FOUND.")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping({"/api/admin/reports/{jobId}", "/api/v1/admin/reports/{jobId}"})
    public JobView job(@PathVariable UUID jobId) {
        return reports.job(jobId);
    }

    @Operation(summary = "Download a report file", description = "The signed link from the job; no bearer token. A "
            + "wrong, altered or expired link is 404 NOT_FOUND.")
    @GetMapping({"/api/admin/reports/{jobId}/download", "/api/v1/admin/reports/{jobId}/download"})
    public ResponseEntity<byte[]> download(@PathVariable UUID jobId, @RequestParam(required = false) Long expires,
            @RequestParam(required = false) String signature) {
        FileContent file = reports.download(jobId, expires, signature);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(file.content());
    }
}
