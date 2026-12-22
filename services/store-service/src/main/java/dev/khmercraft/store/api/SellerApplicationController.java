package dev.khmercraft.store.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.store.domain.SellerApplication;
import dev.khmercraft.store.service.SellerApplicationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Seller application submission and admin review queue (spec §20.7, P7-T12). */
@Tag(name = "Seller Applications")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerApplicationController {

    private final SellerApplicationService applications;

    public SellerApplicationController(SellerApplicationService applications) {
        this.applications = applications;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ApplyRequest(
            String firstName,
            String lastName,
            String phoneNumber,
            String province,
            String primaryCategory) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DecisionRequest(String decision, String rejectionReason, String adminNotes) {
    }

    public record ApplicationResponse(
            UUID id,
            UUID userId,
            String firstName,
            String lastName,
            String phoneNumber,
            String province,
            String primaryCategory,
            String status,
            @LegacyTimestamp Instant submittedAt,
            UUID reviewedBy,
            @LegacyTimestamp Instant reviewedAt,
            String rejectionReason,
            String adminNotes) {

        static ApplicationResponse from(SellerApplication app) {
            return new ApplicationResponse(
                    app.getId(),
                    app.getUserId(),
                    app.getFirstName(),
                    app.getLastName(),
                    app.getPhoneNumber(),
                    app.getProvince(),
                    app.getPrimaryCategory(),
                    app.getStatus(),
                    app.getSubmittedAt(),
                    app.getReviewedBy(),
                    app.getReviewedAt(),
                    app.getRejectionReason(),
                    app.getAdminNotes());
        }
    }

    @Operation(summary = "Submit a seller application")
    @PostMapping({"/api/sellers/apply", "/api/v1/sellers/apply"})
    @ResponseStatus(HttpStatus.CREATED)
    public ApplicationResponse apply(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestBody ApplyRequest request) {
        return ApplicationResponse.from(applications.apply(
                caller.id(),
                request.firstName(),
                request.lastName(),
                request.phoneNumber(),
                request.province(),
                request.primaryCategory()));
    }

    @Operation(summary = "List seller applications (admin)")
    @GetMapping({"/api/sellers/apply", "/api/v1/sellers/apply"})
    public PageResponse<ApplicationResponse> queue(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        Page<SellerApplication> result = applications.queue(caller, status, page, limit);
        return new PageResponse<>(
                result.getContent().stream().map(ApplicationResponse::from).toList(),
                page,
                limit,
                result.getTotalElements());
    }

    @Operation(summary = "Review a seller application (admin)")
    @PatchMapping({"/api/sellers/apply/{applicationId}", "/api/v1/sellers/apply/{applicationId}"})
    public ApplicationResponse decide(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID applicationId,
            @RequestBody DecisionRequest request) {
        return ApplicationResponse.from(applications.decide(
                caller, applicationId, request.decision(), request.rejectionReason(), request.adminNotes()));
    }
}
