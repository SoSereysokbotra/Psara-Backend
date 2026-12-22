package dev.khmercraft.support.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.support.domain.SupportCase;
import dev.khmercraft.support.domain.SupportMessage;
import dev.khmercraft.support.service.SupportCaseService.CaseDetail;
import dev.khmercraft.support.service.SupportCaseService.CasePage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Response shapes of §20.11. Field names follow the legacy case document, with its embedded {@code messages}
 * thread; like it, a view leaves out what is not set. A case carries no money, so the legacy and
 * {@code /api/v1} views are the same; only the v1 lists are pages (C-5). Writers are named, not identified.
 */
public final class SupportViews {

    private SupportViews() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MessageView(UUID id, String senderRole, String senderName, String text, @LegacyTimestamp Instant createdAt) {

        static MessageView of(SupportMessage message) {
            return new MessageView(message.getId(), message.getSenderRole().name(), message.getSenderName(),
                    message.getText(), message.getCreatedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CaseView(
            UUID id,
            String caseNumber,
            UUID storeId,
            UUID sellerUserId,
            UUID buyerUserId,
            UUID orderId,
            String subject,
            String category,
            String description,
            String priority,
            String status,
            String resolution,
            @LegacyTimestamp Instant resolvedAt,
            UUID resolvedBy,
            List<MessageView> messages,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {

        static CaseView of(CaseDetail detail) {
            SupportCase c = detail.supportCase();
            return new CaseView(c.getId(), c.getCaseNumber(), c.getStoreId(), c.getSellerUserId(), c.getBuyerUserId(),
                    c.getOrderId(), c.getSubject(), c.getCategory().name(), c.getDescription(), c.getPriority().name(),
                    c.getStatus().name(), c.getResolution(), c.getResolvedAt(), c.getResolvedBy(),
                    detail.messages().stream().map(MessageView::of).toList(), c.getCreatedAt(), c.getUpdatedAt());
        }
    }

    static List<CaseView> list(List<CaseDetail> details) {
        return details.stream().map(CaseView::of).toList();
    }

    static PageResponse<CaseView> page(CasePage page) {
        return new PageResponse<>(list(page.items()), page.page(), page.limit(), page.total());
    }
}
