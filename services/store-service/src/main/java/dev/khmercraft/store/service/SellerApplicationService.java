package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.web.RequestOrigins;
import dev.khmercraft.store.domain.SellerApplication;
import dev.khmercraft.store.repo.SellerApplicationRepository;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seller application submission and admin review queue (§20.7, P7-T12). A review also appends
 * {@code admin.action.performed.v1} in the same transaction for admin-service's audit log (§21.5, Q-124).
 */
@Service
public class SellerApplicationService {

    private static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private static final Set<String> ADMIN_DECISIONS = Set.of("UNDER_REVIEW", "APPROVED", "REJECTED", "SUSPENDED");
    private static final List<String> ACTIVE_STATUSES = List.of("SUBMITTED", "UNDER_REVIEW", "APPROVED");

    private final SellerApplicationRepository applications;
    private final Outbox outbox;
    private final IdGenerator ids;
    private final Clock clock;

    public SellerApplicationService(
            SellerApplicationRepository applications,
            Outbox outbox,
            IdGenerator ids,
            Clock clock) {
        this.applications = applications;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public SellerApplication apply(
            UUID userId,
            String firstName,
            String lastName,
            String phoneNumber,
            String province,
            String primaryCategory) {
        Map<String, String> errors = new LinkedHashMap<>();
        String fn = requireNonBlank(firstName, "firstName", 60, errors);
        String ln = requireNonBlank(lastName, "lastName", 60, errors);
        String phone = requireNonBlank(phoneNumber, "phoneNumber", 30, errors);
        String prov = requireNonBlank(province, "province", 60, errors);
        String cat = requireNonBlank(primaryCategory, "primaryCategory", 80, errors);
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid application payload", errors);
        }

        if (applications.existsByUserIdAndStatusIn(userId, ACTIVE_STATUSES)) {
            throw new PlatformException(ErrorCode.ALREADY_APPLIED, "Seller application already exists");
        }

        SellerApplication app = new SellerApplication(
                ids.nextId(), userId, fn, ln, phone, prov, cat, clock.instant());
        return applications.save(app);
    }

    @Transactional(readOnly = true)
    public Page<SellerApplication> queue(CurrentUser caller, String status, int page, int limit) {
        requireAdmin(caller);
        if (page < 1 || limit < 1 || limit > 100) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid pagination",
                    Map.of("pagination", "page >= 1 and 1 <= limit <= 100"));
        }
        PageRequest pageRequest = PageRequest.of(page - 1, limit, Sort.by(Sort.Direction.ASC, "submittedAt"));
        if (status != null && !status.isBlank()) {
            return applications.findByStatus(status.trim().toUpperCase(Locale.ROOT), pageRequest);
        }
        return applications.findAll(pageRequest);
    }

    @Transactional
    public SellerApplication decide(
            CurrentUser caller,
            UUID applicationId,
            String rawDecision,
            String rejectionReason,
            String adminNotes) {
        requireAdmin(caller);
        String decision = rawDecision == null ? "" : rawDecision.trim().toUpperCase(Locale.ROOT);
        if (!ADMIN_DECISIONS.contains(decision)) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid decision",
                    Map.of("decision", "must be UNDER_REVIEW, APPROVED, REJECTED or SUSPENDED"));
        }
        String reason = rejectionReason == null ? null : rejectionReason.trim();
        if ("REJECTED".equals(decision) && (reason == null || reason.isEmpty())) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Rejection reason is required",
                    Map.of("rejectionReason", "must not be blank when rejecting"));
        }

        SellerApplication app = applications.findById(applicationId)
                .orElseThrow(() -> new PlatformException(ErrorCode.APPLICATION_NOT_FOUND, "Application not found"));

        String before = app.getStatus();
        app.decide(decision, caller.id(), reason, adminNotes, clock.instant());
        SellerApplication saved = applications.save(app);
        outbox.append(OutboxMessage.of("admin-action", caller.id(), ADMIN_ACTION_PERFORMED, AdminAction.of(
                caller.id(), "SELLER_APPLICATION_REVIEWED", "seller-application", saved.getId(),
                Map.of("status", before), Map.of("status", saved.getStatus()), reason, RequestOrigins.current())));

        if ("APPROVED".equals(decision)) {
            outbox.append(new OutboxMessage(
                    "seller-application", saved.getId(), "store.approved.v1",
                    new StoreEvents.ApplicationDecisionEventData(saved.getId(), saved.getUserId(), decision, null),
                    "application-approved-" + saved.getId()));
        } else if ("REJECTED".equals(decision)) {
            outbox.append(new OutboxMessage(
                    "seller-application", saved.getId(), "store.rejected.v1",
                    new StoreEvents.ApplicationDecisionEventData(saved.getId(), saved.getUserId(), decision, reason),
                    "application-rejected-" + saved.getId()));
        }
        return saved;
    }

    private static void requireAdmin(CurrentUser caller) {
        if (!caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Admin role required");
        }
    }

    private static String requireNonBlank(String raw, String field, int max, Map<String, String> errors) {
        if (raw == null || raw.trim().isEmpty()) {
            errors.put(field, "is required");
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > max) {
            errors.put(field, "must be <= " + max + " characters");
        }
        return trimmed;
    }
}
