package dev.khmercraft.support.api;

import dev.khmercraft.support.service.SupportCaseService.OpenInput;

/**
 * Request bodies of §20.11 and feature 67. Every field is a string the service checks, so a wrong value is one
 * {@code 422 VALIDATION_ERROR} with every problem named, not a parse failure.
 */
public final class SupportRequests {

    private SupportRequests() {
    }

    /** A seller's new case; category defaults to OTHER and priority to MEDIUM. */
    public record OpenCaseRequest(String subject, String category, String description, String priority, String orderId) {

        OpenInput toInput() {
            return new OpenInput(subject, category, description, priority, orderId);
        }
    }

    /** A buyer's new case is about one store (Q-108). */
    public record BuyerCaseRequest(
            String storeId, String subject, String category, String description, String priority, String orderId) {

        OpenInput toInput() {
            return new OpenInput(subject, category, description, priority, orderId);
        }
    }

    /** §20.11 names the field {@code message}; the legacy client sends {@code text}. Both work (Q-107). */
    public record ReplyRequest(String message, String text) {

        String body() {
            return message != null ? message : text;
        }
    }

    public record StatusChangeRequest(String status, String resolution) {
    }
}
