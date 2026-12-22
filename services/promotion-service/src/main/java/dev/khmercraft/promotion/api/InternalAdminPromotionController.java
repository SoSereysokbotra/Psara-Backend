package dev.khmercraft.promotion.api;

import dev.khmercraft.promotion.service.AdminSlideStats;
import dev.khmercraft.promotion.service.AdminSlideStats.SlideStats;
import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Slide counts for admin-service's overview (P12-T12). Service token only (ADR-0025); not in the OpenAPI document. */
@Hidden
@RestController
public class InternalAdminPromotionController {

    private final AdminSlideStats stats;

    public InternalAdminPromotionController(AdminSlideStats stats) {
        this.stats = stats;
    }

    @GetMapping("/internal/admin/slide-stats")
    public SlideStats stats() {
        return stats.stats();
    }
}
