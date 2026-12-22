package dev.khmercraft.notification.api;

import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.notification.service.NotificationQueries;
import dev.khmercraft.notification.service.NotificationRow;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The legacy seller notification feed (§5.10): the owner's notifications about one store, newest first, in the legacy
 * card shape (Q-116). Another seller's store is {@code 404 STORE_NOT_FOUND} (A-7).
 */
@Tag(name = "Seller notifications")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class SellerNotificationController {

    static final String LEGACY = "/api/sellers/my-stores/{storeId}/notifications";
    static final String V1 = "/api/v1/sellers/my-stores/{storeId}/notifications";

    private final NotificationQueries queries;

    public SellerNotificationController(NotificationQueries queries) {
        this.queries = queries;
    }

    /** One card of the legacy feed. */
    public record FeedItem(
            UUID id, String type, String icon, String title, String message, @LegacyTimestamp Instant date,
            boolean read) {

        static FeedItem of(NotificationRow row) {
            Category category = Category.of(row.type());
            return new FeedItem(row.id(), category.name(), category.icon, row.title(), row.body(), row.createdAt(),
                    row.readAt() != null);
        }
    }

    // TODO(decision): Q-116 — the card type and icon per event family are a default.
    /** The legacy feed's card categories and icons, by event family. */
    enum Category {
        ORDER("cart"), ADVERTISEMENT("sparkles"), FINANCE("wallet"), SUPPORT("help"), REVIEW("star"), STORE("store"),
        SYSTEM("bell");

        private final String icon;

        Category(String icon) {
            this.icon = icon;
        }

        static Category of(String type) {
            String family = type == null ? "" : type.substring(0, Math.max(type.indexOf('.'), 0));
            return switch (family) {
                case "order", "payment" -> ORDER;
                case "slide" -> ADVERTISEMENT;
                case "payout", "subscription" -> FINANCE;
                case "support" -> SUPPORT;
                case "review" -> REVIEW;
                case "store" -> STORE;
                default -> SYSTEM;
            };
        }
    }

    @Operation(summary = "A store's notification feed", description = "The 20 newest of the caller's notifications about "
            + "the store, as a bare array of {id,type,icon,title,message,date,read}. Errors: 404 STORE_NOT_FOUND, "
            + "503 UPSTREAM_UNAVAILABLE.")
    @GetMapping({LEGACY, V1})
    public List<FeedItem> feed(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID storeId) {
        return queries.storeFeed(caller.id(), storeId).stream().map(FeedItem::of).toList();
    }
}
