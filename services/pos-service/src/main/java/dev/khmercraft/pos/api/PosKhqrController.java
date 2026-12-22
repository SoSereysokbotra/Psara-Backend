package dev.khmercraft.pos.api;

import static dev.khmercraft.pos.api.PosRegisterController.LEGACY;
import static dev.khmercraft.pos.api.PosRegisterController.V1;

import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.pos.api.PosRequests.KhqrGenerateRequest;
import dev.khmercraft.pos.api.PosRequests.KhqrSettingsRequest;
import dev.khmercraft.pos.api.PosViews.KhqrCheckView;
import dev.khmercraft.pos.api.PosViews.KhqrSettingsView;
import dev.khmercraft.pos.api.PosViews.KhqrView;
import dev.khmercraft.pos.service.KhqrService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * POS KHQR (§20.10): the store's Bakong account, a QR for an amount, and its status. The QR is
 * {@code qrString}; no image is returned (A-15).
 */
@Tag(name = "POS KHQR")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class PosKhqrController {

    private static final String GENERATE = "BAKONG with the store's account, else PAYWAY. Errors: 400 INVALID_AMOUNT, "
            + "404 STORE_NOT_FOUND, 409 KHQR_NOT_SET_UP, 503 PAYMENT_UNAVAILABLE, 503 UPSTREAM_UNAVAILABLE.";

    private final KhqrService khqr;

    public PosKhqrController(KhqrService khqr) {
        this.khqr = khqr;
    }

    @Operation(summary = "The store's KHQR settings", description = "Errors: 404 STORE_NOT_FOUND, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping({LEGACY + "/khqr/settings", V1 + "/khqr/settings"})
    public KhqrSettingsView settings(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return KhqrSettingsView.of(khqr.settings(caller, storeId));
    }

    @Operation(summary = "Set the store's Bakong account", description = "An empty bakongAccountId removes it. Errors: "
            + "404 STORE_NOT_FOUND, 422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.")
    @PutMapping({LEGACY + "/khqr/settings", V1 + "/khqr/settings"})
    public KhqrSettingsView updateSettings(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestBody KhqrSettingsRequest request) {
        return KhqrSettingsView.of(khqr.updateSettings(caller, storeId, request.toInput()));
    }

    @Operation(summary = "A KHQR for an amount", description = GENERATE)
    @PostMapping(LEGACY + "/khqr/generate")
    public KhqrView<BigDecimal> generate(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestBody KhqrGenerateRequest request) {
        return PosViews.LEGACY.khqr(khqr.generate(caller, storeId, request.toInput()));
    }

    @Operation(summary = "A KHQR for an amount (v1 money)", description = GENERATE)
    @PostMapping(V1 + "/khqr/generate")
    public KhqrView<MoneyResponse> generateV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @RequestBody KhqrGenerateRequest request) {
        return PosViews.V1.khqr(khqr.generate(caller, storeId, request.toInput()));
    }

    @Operation(summary = "Is the KHQR paid?", description = "PENDING, PAID or EXPIRED. A Bakong transfer is confirmed by the "
            + "cashier (manual: true). A paid KHQR completes its waiting sale. Errors: 404 STORE_NOT_FOUND, 404 NOT_FOUND, "
            + "503 PAYMENT_UNAVAILABLE, 503 UPSTREAM_UNAVAILABLE.")
    @GetMapping({LEGACY + "/khqr/check/{tranId}", V1 + "/khqr/check/{tranId}"})
    public KhqrCheckView check(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable String tranId) {
        return KhqrCheckView.of(khqr.check(caller, storeId, tranId));
    }
}
