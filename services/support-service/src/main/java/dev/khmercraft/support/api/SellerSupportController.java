package dev.khmercraft.support.api;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.support.api.SupportRequests.OpenCaseRequest;
import dev.khmercraft.support.api.SupportRequests.ReplyRequest;
import dev.khmercraft.support.api.SupportViews.CaseView;
import dev.khmercraft.support.service.SupportCaseService;
import dev.khmercraft.support.service.SupportCaseService.CaseQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A seller's support cases for their store (§20.11). Another seller's store or case is 404 (A-7, BR-56). */
@Tag(name = "Seller support cases")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerSupportController {

    static final String LEGACY = "/api/sellers/my-stores/{storeId}/support-cases";
    static final String V1 = "/api/v1/sellers/my-stores/{storeId}/support-cases";
    private static final String OPEN = "subject and description are required; category defaults to OTHER and priority to "
            + "MEDIUM. The case is OPEN, numbered CASE-YYYY-NNNN, and its description is the first message. Errors: "
            + "404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    private static final String REPLY = "The reply is the seller's (\"message\", or the legacy \"text\") and moves the case "
            + "to IN_PROGRESS. Errors: 404 STORE_NOT_FOUND, 404 NOT_FOUND, 409 CASE_CLOSED, 422 VALIDATION_ERROR, "
            + "503 UPSTREAM_UNAVAILABLE.";

    private final SupportCaseService support;

    public SellerSupportController(SupportCaseService support) {
        this.support = support;
    }

    @Operation(summary = "A store's cases (legacy)", description = "Every case of the store with its messages, newest "
            + "activity first, as a bare array. status filters; page and limit (default 20, at most 100) cut the list "
            + "only when given. Errors: 404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping(LEGACY)
    public List<CaseView> list(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String status, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return SupportViews.list(support.sellerCases(caller, storeId, new CaseQuery(status, page, limit)));
    }

    @Operation(summary = "A store's cases", description = "One page of the store's cases with their messages, newest "
            + "activity first. page is 1-based; limit defaults to 20, at most 100. Errors: 404 STORE_NOT_FOUND, "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping(V1)
    public PageResponse<CaseView> page(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String status, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer limit) {
        return SupportViews.page(support.sellerCasePage(caller, storeId, new CaseQuery(status, page, limit)));
    }

    @Operation(summary = "Open a case", description = OPEN)
    @PostMapping({LEGACY, V1})
    @ResponseStatus(HttpStatus.CREATED)
    public CaseView open(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody OpenCaseRequest request) {
        return CaseView.of(support.sellerOpen(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Reply to a case (legacy)", description = "Answers 200, as the legacy API did. " + REPLY)
    @PostMapping(LEGACY + "/{caseId}/reply")
    public CaseView replyLegacy(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable UUID caseId, @RequestBody ReplyRequest request) {
        return CaseView.of(support.sellerReply(caller, storeId, caseId, request.body()));
    }

    @Operation(summary = "Reply to a case", description = "Answers 201 with the case and its new message. " + REPLY)
    @PostMapping(V1 + "/{caseId}/reply")
    @ResponseStatus(HttpStatus.CREATED)
    public CaseView reply(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable UUID caseId, @RequestBody ReplyRequest request) {
        return CaseView.of(support.sellerReply(caller, storeId, caseId, request.body()));
    }
}
