package dev.khmercraft.support.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.support.domain.SupportCase;
import dev.khmercraft.support.domain.SupportMessage;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Support events through the outbox, in the caller's transaction (A-14; spec Appendix A). The keys name the
 * record, so a retried write never publishes twice; a case resolved again after a reopen is a new event.
 */
@Component
public class SupportEvents {

    public static final String CASE_OPENED = "support.case.opened.v1";
    public static final String MESSAGE_ADDED = "support.message.added.v1";
    public static final String CASE_RESOLVED = "support.case.resolved.v1";

    /** The preview of a message is its start, so a notification never carries a whole thread (Q-110). */
    static final int PREVIEW_LENGTH = 120;

    private static final String AGGREGATE = "support-case";

    private final Outbox outbox;

    public SupportEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    /** {@code buyerId} is present only on a buyer's case. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CaseOpenedData(UUID caseId, UUID storeId, UUID buyerId, String subject, String priority) {
    }

    public record MessageAddedData(UUID caseId, String senderRole, String preview) {
    }

    /** {@code resolution} is left out when the admin gave none. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CaseResolvedData(UUID caseId, String resolution, UUID resolvedBy) {
    }

    void caseOpened(SupportCase opened) {
        outbox.append(new OutboxMessage(AGGREGATE, opened.getId(), CASE_OPENED,
                new CaseOpenedData(opened.getId(), opened.getStoreId(), opened.getBuyerUserId(), opened.getSubject(),
                        opened.getPriority().name()),
                AGGREGATE + ":" + opened.getId() + ":opened"));
    }

    void messageAdded(SupportMessage message) {
        outbox.append(new OutboxMessage(AGGREGATE, message.getCaseId(), MESSAGE_ADDED,
                new MessageAddedData(message.getCaseId(), message.getSenderRole().name(), preview(message.getText())),
                "support-message:" + message.getId() + ":added"));
    }

    void caseResolved(SupportCase settled) {
        outbox.append(new OutboxMessage(AGGREGATE, settled.getId(), CASE_RESOLVED,
                new CaseResolvedData(settled.getId(), settled.getResolution(), settled.getResolvedBy()),
                AGGREGATE + ":" + settled.getId() + ":resolved:" + settled.getResolvedAt().toEpochMilli()));
    }

    static String preview(String text) {
        if (text.codePointCount(0, text.length()) <= PREVIEW_LENGTH) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, PREVIEW_LENGTH - 1)) + "…";
    }
}
