package dev.khmercraft.store.api;

import dev.khmercraft.store.service.AdminStoreQueries;
import dev.khmercraft.store.service.AdminStoreQueries.StorePage;
import dev.khmercraft.store.service.AdminStoreQueries.StoreSearch;
import dev.khmercraft.store.service.AdminStoreQueries.StoreStats;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Store figures for admin-service's overview and sellers list (P12-T12). Service token only (ADR-0025); not in the
 * exported OpenAPI document.
 */
@Hidden
@RestController
public class InternalAdminStoreController {

    private final AdminStoreQueries queries;

    public InternalAdminStoreController(AdminStoreQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/internal/admin/store-stats")
    public StoreStats stats(@RequestParam Instant since, @RequestParam Instant seriesFrom) {
        return queries.stats(since, seriesFrom);
    }

    /** A {@code POST} because the id lists can be long. */
    @PostMapping("/internal/admin/stores/search")
    public StorePage search(@RequestBody StoreSearch search) {
        return queries.search(search);
    }
}
