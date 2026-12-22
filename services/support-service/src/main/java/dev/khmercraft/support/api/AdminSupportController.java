package dev.khmercraft.support.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.support.api.SupportRequests.ReplyRequest;
import dev.khmercraft.support.api.SupportRequests.StatusChangeRequest;
import dev.khmercraft.support.api.SupportViews.CaseView;
import dev.khmercraft.support.service.SupportCaseService;
import dev.khmercraft.support.service.SupportCaseService.CaseQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The admin case queue (feature 67, §5.11): every store's cases, status changes and replies. ADMIN only. */
@Tag(name = "Admin support cases")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping({"/api/admin/support-cases", "/api/v1/admin/support-cases"})
public class AdminSupportController {

    private final SupportCaseService support;

    public AdminSupportController(SupportCaseService support) {
        this.support = support;
    }

    @Operation(summary = "The case queue", description = "One page of cases with their messages, newest activity first; "
            + "status and storeId filter. page is 1-based; limit defaults to 20, at most 100. Errors: 403 FORBIDDEN, "
            + "422 VALIDATION_ERROR.")
    @GetMapping
    public PageResponse<CaseView> list(@RequestParam(required = false) String status,
            @RequestParam(required = false) String storeId, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return SupportViews.page(support.adminCases(new CaseQuery(status, page, limit), storeId));
    }

    @Operation(summary = "Change a case's status", description = "Moves along OPEN → IN_PROGRESS → WAITING_FOR_SELLER → "
            + "RESOLVED/CLOSED; a RESOLVED case may be reopened and nothing leaves CLOSED. resolution is accepted with "
            + "RESOLVED or CLOSED. Errors: 403 FORBIDDEN, 404 NOT_FOUND, 409 ILLEGAL_TRANSITION, 409 ALREADY_IN_STATUS, "
            + "422 VALIDATION_ERROR.")
    @PatchMapping("/{caseId}")
    public CaseView change(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID caseId,
            @RequestBody StatusChangeRequest request) {
        return CaseView.of(support.adminChange(caller, caseId, request.status(), request.resolution()));
    }

    @Operation(summary = "Reply to a case", description = "The reply is support's (\"message\", or \"text\") and the case "
            + "then waits for the seller. Errors: 403 FORBIDDEN, 404 NOT_FOUND, 409 CASE_CLOSED, 422 VALIDATION_ERROR.")
    @PostMapping("/{caseId}/reply")
    @ResponseStatus(HttpStatus.CREATED)
    public CaseView reply(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID caseId,
            @RequestBody ReplyRequest request) {
        return CaseView.of(support.adminReply(caller, caseId, request.body()));
    }
}
