package dev.khmercraft.share.api;

import dev.khmercraft.share.client.UpstreamUnavailableException;
import dev.khmercraft.share.config.ShareLinks;
import dev.khmercraft.share.domain.SharePreview;
import dev.khmercraft.share.service.SharePreviews;
import dev.khmercraft.share.web.SharePage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public share pages (§5.16, §20.14, P12-T11), on the legacy paths and their {@code /api/v1} aliases. Every answer
 * is HTML with {@code X-Robots-Tag: noindex} and {@code Referrer-Policy: no-referrer}: a preview is cached 300 s, the
 * generic {@code 404} page 60 s (legacy), and the page shown when catalog or store is down never (Q-122).
 */
@Tag(name = "Share pages")
@SecurityRequirements
@RestController
public class ShareController {

    static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);
    private static final Logger log = LoggerFactory.getLogger(ShareController.class);

    private final SharePreviews previews;
    private final ShareLinks links;

    public ShareController(SharePreviews previews, ShareLinks links) {
        this.previews = previews;
        this.links = links;
    }

    @Operation(summary = "Product preview page", description = "An Open Graph page for a published product, by id. "
            + "A missing, draft or archived product, or a malformed id, is the generic 404 page.")
    @ApiResponse(responseCode = "200", description = "The preview page",
            content = @Content(mediaType = "text/html", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "The generic unavailable page",
            content = @Content(mediaType = "text/html", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "503", description = "catalog-service did not answer",
            content = @Content(mediaType = "text/html", schema = @Schema(type = "string")))
    @GetMapping(value = {"/api/share/product/{id}", "/api/v1/share/product/{id}"}, produces = "text/html")
    public ResponseEntity<String> product(@PathVariable String id) {
        return answer(() -> previews.product(id));
    }

    @Operation(summary = "Store preview page", description = "An Open Graph page for an open store, by id or slug, "
            + "or one category of it (category, sub). A category the store does not sell is ignored. A missing or "
            + "unfinished store is the generic 404 page.")
    @ApiResponse(responseCode = "200", description = "The preview page",
            content = @Content(mediaType = "text/html", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "The generic unavailable page",
            content = @Content(mediaType = "text/html", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "503", description = "store-service or catalog-service did not answer",
            content = @Content(mediaType = "text/html", schema = @Schema(type = "string")))
    @GetMapping(value = {"/api/share/store/{idOrSlug}", "/api/v1/share/store/{idOrSlug}"}, produces = "text/html")
    public ResponseEntity<String> store(@PathVariable String idOrSlug,
            @RequestParam(required = false) String category, @RequestParam(required = false) String sub) {
        return answer(() -> previews.store(idOrSlug, category, sub));
    }

    private ResponseEntity<String> answer(Supplier<Optional<SharePreview>> build) {
        Optional<SharePreview> preview;
        try {
            preview = build.get();
        } catch (UpstreamUnavailableException unavailable) {
            log.warn("share page not built: {}", unavailable.getMessage());
            return page(HttpStatus.SERVICE_UNAVAILABLE, CacheControl.noStore(), SharePage.busy(links.web()));
        }
        return preview
                .map(found -> page(HttpStatus.OK, CacheControl.maxAge(Duration.ofSeconds(300)).cachePublic(),
                        SharePage.preview(found)))
                .orElseGet(() -> page(HttpStatus.NOT_FOUND,
                        CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic(),
                        SharePage.unavailable(links.web())));
    }

    private static ResponseEntity<String> page(HttpStatus status, CacheControl cache, String html) {
        return ResponseEntity.status(status)
                .contentType(HTML)
                .cacheControl(cache)
                .header("X-Robots-Tag", "noindex")
                .header("Referrer-Policy", "no-referrer")
                .body(html);
    }
}
