package dev.khmercraft.support.api;

import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.support.api.SupportRequests.BuyerCaseRequest;
import dev.khmercraft.support.api.SupportViews.CaseView;
import dev.khmercraft.support.service.SupportCaseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A buyer's case about a store (feature 67, SUPPORT-1): the store's seller and the admins see it. */
@Tag(name = "Buyer support cases")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class BuyerSupportController {

    private final SupportCaseService support;

    public BuyerSupportController(SupportCaseService support) {
        this.support = support;
    }

    @Operation(summary = "Open a case about a store", description = "storeId, subject and description are required; "
            + "orderId is optional. category defaults to OTHER and priority to MEDIUM. The case is OPEN and its "
            + "description is the first message. Errors: 404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, "
            + "503 UPSTREAM_UNAVAILABLE.")
    @PostMapping({"/api/support-cases", "/api/v1/support-cases"})
    @ResponseStatus(HttpStatus.CREATED)
    public CaseView open(@Parameter(hidden = true) CurrentUser caller, @RequestBody BuyerCaseRequest request) {
        return CaseView.of(support.buyerOpen(caller, request.storeId(), request.toInput()));
    }
}
