package dev.khmercraft.pos.api;

import dev.khmercraft.pos.api.PosRequests.RegisterRequest;
import dev.khmercraft.pos.api.PosViews.RegisterView;
import dev.khmercraft.pos.service.RegisterService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A store's POS registers (§20.10). Another seller's store or register is 404 (A-7, POS-11). */
@Tag(name = "POS registers")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class PosRegisterController {

    static final String LEGACY = "/api/sellers/my-stores/{storeId}/pos";
    static final String V1 = "/api/v1/sellers/my-stores/{storeId}/pos";

    private final RegisterService registers;

    public PosRegisterController(RegisterService registers) {
        this.registers = registers;
    }

    @Operation(summary = "A store's registers", description = "Oldest first. A store with none gets \"Main Register\" "
            + "(REG-01), as in the legacy POS. Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping({LEGACY + "/registers", V1 + "/registers"})
    public List<RegisterView> list(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return registers.list(caller, storeId).stream().map(RegisterView::of).toList();
    }

    @Operation(summary = "Add a register", description = "registerNumber defaults to REG-NN. Errors: 404 STORE_NOT_FOUND, "
            + "409 REGISTER_NUMBER_TAKEN, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PostMapping({LEGACY + "/registers", V1 + "/registers"})
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterView create(
            @Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId, @RequestBody RegisterRequest request) {
        return RegisterView.of(registers.create(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Change a register", description = "Only the given fields change; settings are merged. Errors: "
            + "404 STORE_NOT_FOUND, 404 NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PatchMapping({LEGACY + "/registers/{registerId}", V1 + "/registers/{registerId}"})
    public RegisterView update(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable UUID registerId, @RequestBody RegisterRequest request) {
        return RegisterView.of(registers.update(caller, storeId, registerId, request.toInput()));
    }
}
