package dev.khmercraft.pos.api;

import static dev.khmercraft.pos.api.PosRegisterController.LEGACY;
import static dev.khmercraft.pos.api.PosRegisterController.V1;

import dev.khmercraft.pos.api.PosViews.KhqrSimulationView;
import dev.khmercraft.pos.service.KhqrService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Parameter;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dev only: absent (404) outside the {@code dev} profile, so never in production (§20.10, POS-12). */
@Hidden
@Profile("dev")
@RestController
public class DevKhqrSimulateController {

    private final KhqrService khqr;

    public DevKhqrSimulateController(KhqrService khqr) {
        this.khqr = khqr;
    }

    @PostMapping({LEGACY + "/khqr/simulate/{tranId}", V1 + "/khqr/simulate/{tranId}"})
    public KhqrSimulationView simulate(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId,
            @PathVariable String tranId) {
        return KhqrSimulationView.of(khqr.simulate(caller, storeId, tranId));
    }
}
