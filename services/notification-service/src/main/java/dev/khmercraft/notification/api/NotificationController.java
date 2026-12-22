package dev.khmercraft.notification.api;

import dev.khmercraft.notification.service.NotificationQueries;
import dev.khmercraft.notification.service.NotificationQueries.NotificationPage;
import dev.khmercraft.notification.service.NotificationStream;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The caller's own notifications (§5.10, §20.16, feature 74). The legacy and the v1 routes answer the same shape
 * (Q-116); another user's notification is {@code 404 NOT_FOUND} (A-7).
 */
@Tag(name = "Notifications")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class NotificationController {

    static final String LEGACY = "/api/notifications";
    static final String V1 = "/api/v1/notifications";

    private final NotificationQueries queries;
    private final NotificationStream stream;

    public NotificationController(NotificationQueries queries, NotificationStream stream) {
        this.queries = queries;
        this.stream = stream;
    }

    @Operation(summary = "My notifications", description = "Newest first. page is 1-based; limit defaults to 20, at most "
            + "100; unreadOnly=true lists unread ones only and total counts them. Errors: 422 VALIDATION_ERROR.")
    @GetMapping({LEGACY, V1})
    public NotificationPage list(@Parameter(hidden = true) CurrentUser caller,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Boolean unreadOnly) {
        return queries.list(caller.id(), page, limit, unreadOnly);
    }

    @Operation(summary = "Mark one read", description = "Idempotent: the first read time stays (NOTIF-3). "
            + "Errors: 404 NOT_FOUND.")
    @PatchMapping({LEGACY + "/{id}/read", V1 + "/{id}/read"})
    public Map<String, Object> markRead(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        queries.markRead(caller.id(), id);
        return Map.of("read", true);
    }

    @Operation(summary = "Mark all read", description = "Marks every unread notification of the caller read and "
            + "answers how many changed. POST per §20.16 (Q-116).")
    @ApiResponse(responseCode = "200", description = "{updated: n}")
    @ApiResponse(responseCode = "401", description = "Not signed in")
    @PostMapping({LEGACY + "/read-all", V1 + "/read-all"})
    public Map<String, Object> markAllRead(@Parameter(hidden = true) CurrentUser caller) {
        return Map.of("updated", queries.markAllRead(caller.id()));
    }

    @Operation(summary = "Live notifications", description = "A server-sent event stream: each new notification is an "
            + "event named notification whose id is the notification id and whose data is the notification. A comment "
            + "line keeps it open every 25 s. Last-Event-ID resumes after that notification without duplicates "
            + "(Q-114). A client that cannot stream polls the list every 60 s. Errors: 429 RATE_LIMITED.")
    @GetMapping(value = {LEGACY + "/stream", V1 + "/stream"}, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Parameter(hidden = true) CurrentUser caller,
            @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId) {
        return stream.open(caller.id(), lastEventId);
    }
}
