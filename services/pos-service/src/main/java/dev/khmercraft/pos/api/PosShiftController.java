package dev.khmercraft.pos.api;

import static dev.khmercraft.pos.api.PosRegisterController.LEGACY;
import static dev.khmercraft.pos.api.PosRegisterController.V1;

import com.fasterxml.jackson.databind.node.NullNode;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.pos.api.PosRequests.CashMovementRequest;
import dev.khmercraft.pos.api.PosRequests.CloseShiftRequest;
import dev.khmercraft.pos.api.PosRequests.OpenShiftRequest;
import dev.khmercraft.pos.api.PosViews.Mapper;
import dev.khmercraft.pos.api.PosViews.ShiftPageView;
import dev.khmercraft.pos.api.PosViews.ShiftView;
import dev.khmercraft.pos.service.ShiftService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shifts and the cash drawer (§20.10). {@code expectedCash = startingCash + cashSales + cashIn − cashOut −
 * refundsTotal}; {@code variance = actualCash − expectedCash}. Close and cash movements act on the store's
 * most recently opened shift, as in the legacy POS.
 */
@Tag(name = "POS shifts")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class PosShiftController {

    private static final String CURRENT = "The open shift, or JSON null. Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.";
    private static final String OPEN = "One open shift per register; registerId defaults to the first register. "
            + "Errors: 400 SHIFT_ALREADY_OPEN, 404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    private static final String CLOSE = "Sets actualCash and variance. Errors: 404 STORE_NOT_FOUND, 404 NOT_FOUND (no open "
            + "shift), 409 ILLEGAL_TRANSITION (closed meanwhile), 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    private static final String MOVEMENT = "IN adds to and OUT takes from the drawer; ADJUSTMENT sets expectedCash to the "
            + "formula plus the amount. Errors: 400 INVALID_AMOUNT, 404 STORE_NOT_FOUND, 404 NOT_FOUND (no open shift), "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    private static final String LIST = "Latest opened first; limit defaults to 20. Errors: 404 STORE_NOT_FOUND, "
            + "503 UPSTREAM_UNAVAILABLE.";

    private final ShiftService shifts;

    public PosShiftController(ShiftService shifts) {
        this.shifts = shifts;
    }

    @Operation(summary = "The open shift", description = CURRENT)
    @ApiResponse(responseCode = "200", description = "The open shift, or null",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ShiftView.class, nullable = true)))
    @GetMapping(LEGACY + "/shift")
    public Object current(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String registerId) {
        return current(PosViews.LEGACY, caller, storeId, registerId);
    }

    @Operation(summary = "The open shift (v1 money)", description = CURRENT)
    @ApiResponse(responseCode = "200", description = "The open shift, or null",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ShiftView.class, nullable = true)))
    @GetMapping(V1 + "/shift")
    public Object currentV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) String registerId) {
        return current(PosViews.V1, caller, storeId, registerId);
    }

    @Operation(summary = "Open a shift", description = OPEN)
    @PostMapping(LEGACY + "/shift/open")
    @ResponseStatus(HttpStatus.CREATED)
    public ShiftView<BigDecimal> open(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody OpenShiftRequest request) {
        return PosViews.LEGACY.shift(shifts.open(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Open a shift (v1 money)", description = OPEN)
    @PostMapping(V1 + "/shift/open")
    @ResponseStatus(HttpStatus.CREATED)
    public ShiftView<MoneyResponse> openV1(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody OpenShiftRequest request) {
        return PosViews.V1.shift(shifts.open(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Close the shift", description = CLOSE)
    @PostMapping(LEGACY + "/shift/close")
    public ShiftView<BigDecimal> close(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody CloseShiftRequest request) {
        return PosViews.LEGACY.shift(shifts.close(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Close the shift (v1 money)", description = CLOSE)
    @PostMapping(V1 + "/shift/close")
    public ShiftView<MoneyResponse> closeV1(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody CloseShiftRequest request) {
        return PosViews.V1.shift(shifts.close(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Record a cash movement", description = MOVEMENT)
    @PostMapping(LEGACY + "/shift/cash-movement")
    public ShiftView<BigDecimal> movement(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody CashMovementRequest request) {
        return PosViews.LEGACY.shift(shifts.movement(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Record a cash movement (v1 money)", description = MOVEMENT)
    @PostMapping(V1 + "/shift/cash-movement")
    public ShiftView<MoneyResponse> movementV1(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody CashMovementRequest request) {
        return PosViews.V1.shift(shifts.movement(caller, storeId, request.toInput()));
    }

    @Operation(summary = "A store's shifts", description = LIST)
    @GetMapping(LEGACY + "/shifts")
    public ShiftPageView<BigDecimal> list(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer limit) {
        return PosViews.LEGACY.shifts(shifts.list(caller, storeId, page, limit));
    }

    @Operation(summary = "A store's shifts (v1 money)", description = LIST)
    @GetMapping(V1 + "/shifts")
    public ShiftPageView<MoneyResponse> listV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer limit) {
        return PosViews.V1.shifts(shifts.list(caller, storeId, page, limit));
    }

    private <M> Object current(Mapper<M> mapper, CurrentUser caller, UUID storeId, String registerId) {
        return shifts.current(caller, storeId, registerId).<Object>map(mapper::shift).orElse(NullNode.getInstance());
    }
}
