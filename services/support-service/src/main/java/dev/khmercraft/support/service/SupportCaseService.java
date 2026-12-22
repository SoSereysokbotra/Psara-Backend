package dev.khmercraft.support.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.support.client.StoreClient;
import dev.khmercraft.support.client.StoreClient.StoreSummary;
import dev.khmercraft.support.domain.CaseNumbers;
import dev.khmercraft.support.domain.SenderRole;
import dev.khmercraft.support.domain.SupportCase;
import dev.khmercraft.support.domain.SupportCategory;
import dev.khmercraft.support.domain.SupportMessage;
import dev.khmercraft.support.domain.SupportPriority;
import dev.khmercraft.support.domain.SupportStatus;
import dev.khmercraft.support.domain.SupportStatusPolicy;
import dev.khmercraft.support.repo.SupportCaseRepository;
import dev.khmercraft.support.repo.SupportMessageRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Support cases (§5.11, §20.11, feature 67): a seller's cases for their store, a buyer's case about a store, and
 * the admin queue. The store is looked up before any transaction (A-6); a store that is not the caller's is
 * {@code 404 STORE_NOT_FOUND} and a case of another store {@code 404 NOT_FOUND}, the legacy code (A-7).
 */
@Service
public class SupportCaseService {

    static final int MAX_TEXT = 10_000;
    static final int MAX_SUBJECT = 200;
    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 100;

    /*
     * TODO(decision): the legacy thread named the writer after their user account, and auth-service has no
     * GET /internal/users/{id} yet (§20.17). Default applied: the legacy fallback "Store Owner" for a seller, and
     * a role label for the others. See docs/decisions/open-questions.md Q-110.
     */
    static final String SELLER_NAME = "Store Owner";
    static final String ADMIN_NAME = "Psara Support";
    static final String BUYER_NAME = "Customer";

    private final SupportCaseRepository cases;
    private final SupportMessageRepository messages;
    private final StoreClient stores;
    private final SupportEvents events;
    private final CaseNumbers numbers;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public SupportCaseService(
            SupportCaseRepository cases, SupportMessageRepository messages, StoreClient stores, SupportEvents events,
            CaseNumbers numbers, IdGenerator ids, Clock clock, PlatformTransactionManager transactionManager) {
        this.cases = cases;
        this.messages = messages;
        this.stores = stores;
        this.events = events;
        this.numbers = numbers;
        this.ids = ids;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** A case with its thread, oldest message first. */
    public record CaseDetail(SupportCase supportCase, List<SupportMessage> messages) {
    }

    public record CasePage(List<CaseDetail> items, int page, int limit, long total) {
    }

    /** {@code page} and {@code limit} are 1-based and optional; {@code status} filters when given. */
    public record CaseQuery(String status, Integer page, Integer limit) {

        boolean paged() {
            return page != null || limit != null;
        }
    }

    /** What a seller or a buyer sends to open a case; the strings are checked here, not by Jackson. */
    public record OpenInput(String subject, String category, String description, String priority, String orderId) {
    }

    // ------------------------------------------------------------------ seller

    /**
     * The legacy list: every case of the store, newest activity first, as a bare array. {@code status} filters
     * and {@code page}/{@code limit} cut it only when they are given (Q-107).
     */
    public List<CaseDetail> sellerCases(CurrentUser caller, UUID storeId, CaseQuery query) {
        owned(caller, storeId);
        SupportStatus status = status(query.status());
        if (query.paged()) {
            return sellerPage(storeId, status, query).items();
        }
        List<SupportCase> found = status == null
                ? cases.findByStoreId(storeId, SupportCaseRepository.NEWEST_ACTIVITY)
                : cases.findByStoreIdAndStatus(storeId, status, SupportCaseRepository.NEWEST_ACTIVITY);
        return withThreads(found);
    }

    /** The {@code /api/v1} list: one page (C-5). */
    public CasePage sellerCasePage(CurrentUser caller, UUID storeId, CaseQuery query) {
        owned(caller, storeId);
        return sellerPage(storeId, status(query.status()), query);
    }

    private CasePage sellerPage(UUID storeId, SupportStatus status, CaseQuery query) {
        PageRequest request = pageRequest(query);
        Page<SupportCase> found = status == null
                ? cases.findByStoreId(storeId, request)
                : cases.findByStoreIdAndStatus(storeId, status, request);
        return page(found, request);
    }

    /** STORE-13: a seller's case gets the next case number, and its description is the first message. */
    public CaseDetail sellerOpen(CurrentUser caller, UUID storeId, OpenInput input) {
        StoreSummary store = owned(caller, storeId);
        Opening opening = opening(input, false, null);
        return open(new SupportCase.Opening(store.id(), caller.id(), null, opening.orderId(), opening.subject(),
                opening.category(), opening.description(), opening.priority()), caller.id(), SenderRole.SELLER);
    }

    /** SUPPORT-3: the reply is added as the seller's; a CLOSED case takes none (STORE-14). */
    public CaseDetail sellerReply(CurrentUser caller, UUID storeId, UUID caseId, String text) {
        owned(caller, storeId);
        return reply(caseId, storeId, caller.id(), SenderRole.SELLER, replyText(text));
    }

    // ------------------------------------------------------------------ buyer

    /**
     * SUPPORT-1: a buyer opens a case about a store. The store must exist; its owner is the case's seller, who
     * then sees it in their list (Q-108).
     *
     * <p>TODO(decision): {@code support_cases.store_id} is NOT NULL, so a buyer's case names a store; the
     * {@code orderId} is kept as given, not checked against order-service, and no endpoint yet lets a buyer list
     * or answer their cases (§20.11 names none). Default applied: as written here. See
     * docs/decisions/open-questions.md Q-108.
     */
    public CaseDetail buyerOpen(CurrentUser caller, String storeId, OpenInput input) {
        Opening opening = opening(input, true, storeId);
        StoreSummary store = stores.find(opening.storeId())
                .orElseThrow(() -> new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found"));
        return open(new SupportCase.Opening(store.id(), store.ownerId(), caller.id(), opening.orderId(),
                opening.subject(), opening.category(), opening.description(), opening.priority()), caller.id(),
                SenderRole.BUYER);
    }

    // ------------------------------------------------------------------ admin

    /** The admin queue: every case, newest activity first, optionally of one status or one store. */
    public CasePage adminCases(CaseQuery query, String storeId) {
        SupportStatus status = status(query.status());
        UUID store = storeId == null || storeId.isBlank() ? null : uuid("storeId", storeId);
        PageRequest request = pageRequest(query);
        Page<SupportCase> found;
        if (store != null) {
            found = status == null ? cases.findByStoreId(store, request) : cases.findByStoreIdAndStatus(store, status, request);
        } else {
            found = status == null ? cases.findAll(request) : cases.findByStatus(status, request);
        }
        return page(found, request);
    }

    /**
     * SUPPORT-2: an admin moves a case along the status machine. RESOLVED and CLOSED record who settled it;
     * the first settling publishes {@code support.case.resolved.v1}.
     */
    public CaseDetail adminChange(CurrentUser caller, UUID caseId, String statusValue, String resolutionValue) {
        Problems problems = new Problems();
        SupportStatus next = null;
        if (Problems.trimToNull(statusValue) == null) {
            problems.add("status", "is required");
        } else {
            next = Problems.parseEnum(SupportStatus.class, statusValue);
            if (next == null) {
                problems.add("status", "must be one of " + List.of(SupportStatus.values()));
            }
        }
        String resolution = problems.text("resolution", resolutionValue, MAX_TEXT);
        if (resolution != null && next != null && !SupportStatusPolicy.isSettled(next)) {
            problems.add("resolution", "is only accepted with RESOLVED or CLOSED");
        }
        problems.throwIfAny();
        SupportStatus target = next;
        return transactions.execute(tx -> {
            SupportCase supportCase = cases.findByIdForUpdate(caseId).orElseThrow(SupportCaseService::caseNotFound);
            SupportStatus from = supportCase.getStatus();
            switch (SupportStatusPolicy.change(from, target)) {
                case ALREADY_IN_STATUS -> throw new PlatformException(ErrorCode.ALREADY_IN_STATUS,
                        "Support case is already " + target, Map.of("status", target.name()));
                case ILLEGAL -> throw new PlatformException(ErrorCode.ILLEGAL_TRANSITION,
                        "Cannot move a support case from " + from + " to " + target,
                        Map.of("from", from.name(), "to", target.name()));
                case ALLOWED -> supportCase.moveTo(target, resolution, caller.id(), now());
            }
            if (!SupportStatusPolicy.isSettled(from) && SupportStatusPolicy.isSettled(target)) {
                events.caseResolved(supportCase);
            }
            return detail(supportCase);
        });
    }

    /** SUPPORT-3: an admin's reply asks the seller, so the case waits for them. */
    public CaseDetail adminReply(CurrentUser caller, UUID caseId, String text) {
        return reply(caseId, null, caller.id(), SenderRole.ADMIN, replyText(text));
    }

    // ------------------------------------------------------------------ shared

    private CaseDetail open(SupportCase.Opening opening, UUID writer, SenderRole role) {
        return transactions.execute(tx -> {
            Instant now = now();
            SupportCase opened = cases.save(SupportCase.open(ids.nextId(), numbers.format(cases.nextCaseNumber()), opening, now));
            messages.save(new SupportMessage(ids.nextId(), opened.getId(), writer, role, senderName(role),
                    opened.getDescription(), now));
            events.caseOpened(opened);
            return detail(opened);
        });
    }

    private CaseDetail reply(UUID caseId, UUID storeId, UUID writer, SenderRole role, String text) {
        return transactions.execute(tx -> {
            SupportCase supportCase = cases.findByIdForUpdate(caseId)
                    .filter(found -> storeId == null || storeId.equals(found.getStoreId()))
                    .orElseThrow(SupportCaseService::caseNotFound);
            if (!SupportStatusPolicy.acceptsReplies(supportCase.getStatus())) {
                throw new PlatformException(ErrorCode.CASE_CLOSED, "Support case is closed");
            }
            Instant now = now();
            SupportMessage message = messages.save(
                    new SupportMessage(ids.nextId(), caseId, writer, role, senderName(role), text, now));
            supportCase.replied(role, now);
            events.messageAdded(message);
            return detail(supportCase);
        });
    }

    private StoreSummary owned(CurrentUser caller, UUID storeId) {
        return stores.find(storeId)
                .filter(store -> caller.id().equals(store.ownerId()))
                .orElseThrow(() -> new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found"));
    }

    private record Opening(
            UUID storeId, String subject, SupportCategory category, String description, SupportPriority priority,
            UUID orderId) {
    }

    /** Checks a new case; category and priority default as in the legacy API (OTHER, MEDIUM). */
    private static Opening opening(OpenInput input, boolean needsStore, String storeValue) {
        Problems problems = new Problems();
        UUID storeId = null;
        if (needsStore) {
            if (Problems.trimToNull(storeValue) == null) {
                problems.add("storeId", "is required");
            } else {
                storeId = parse(problems, "storeId", storeValue);
            }
        }
        String subject = problems.required("subject", input.subject(), 1, MAX_SUBJECT);
        String description = problems.required("description", input.description(), 1, MAX_TEXT);
        SupportCategory category = choice(problems, "category", SupportCategory.class, input.category(), SupportCategory.OTHER);
        SupportPriority priority = choice(problems, "priority", SupportPriority.class, input.priority(), SupportPriority.MEDIUM);
        UUID orderId = Problems.trimToNull(input.orderId()) == null ? null : parse(problems, "orderId", input.orderId());
        problems.throwIfAny();
        return new Opening(storeId, subject, category, description, priority, orderId);
    }

    private static <E extends Enum<E>> E choice(Problems problems, String field, Class<E> type, String value, E fallback) {
        if (Problems.trimToNull(value) == null) {
            return fallback;
        }
        E parsed = Problems.parseEnum(type, value);
        if (parsed == null) {
            problems.add(field, "must be one of " + List.of(type.getEnumConstants()));
        }
        return parsed;
    }

    private static UUID parse(Problems problems, String field, String value) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException malformed) {
            problems.add(field, "is malformed");
            return null;
        }
    }

    private static UUID uuid(String field, String value) {
        Problems problems = new Problems();
        UUID parsed = parse(problems, field, value);
        problems.throwIfAny();
        return parsed;
    }

    private static String replyText(String text) {
        Problems problems = new Problems();
        String reply = problems.required("message", text, 1, MAX_TEXT);
        problems.throwIfAny();
        return reply;
    }

    private static SupportStatus status(String value) {
        if (Problems.trimToNull(value) == null) {
            return null;
        }
        SupportStatus status = Problems.parseEnum(SupportStatus.class, value);
        if (status == null) {
            throw Problems.single("status", "must be one of " + List.of(SupportStatus.values()));
        }
        return status;
    }

    private static PageRequest pageRequest(CaseQuery query) {
        Problems problems = new Problems();
        int page = query.page() == null ? 1 : query.page();
        int limit = query.limit() == null ? DEFAULT_LIMIT : query.limit();
        if (page < 1) {
            problems.add("page", "must be 1 or greater");
        }
        if (limit < 1) {
            problems.add("limit", "must be 1 or greater");
        }
        problems.throwIfAny();
        return PageRequest.of(page - 1, Math.min(limit, MAX_LIMIT), SupportCaseRepository.NEWEST_ACTIVITY);
    }

    private CasePage page(Page<SupportCase> found, PageRequest request) {
        return new CasePage(withThreads(found.getContent()), request.getPageNumber() + 1, request.getPageSize(),
                found.getTotalElements());
    }

    private List<CaseDetail> withThreads(List<SupportCase> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<SupportMessage>> threads = messages
                .findByCaseIdInOrderByCreatedAtAscIdAsc(found.stream().map(SupportCase::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(SupportMessage::getCaseId, LinkedHashMap::new, Collectors.toList()));
        return found.stream()
                .map(supportCase -> new CaseDetail(supportCase, threads.getOrDefault(supportCase.getId(), List.of())))
                .toList();
    }

    private CaseDetail detail(SupportCase supportCase) {
        return withThreads(List.of(supportCase)).get(0);
    }

    private static String senderName(SenderRole role) {
        return switch (role) {
            case SELLER -> SELLER_NAME;
            case BUYER -> BUYER_NAME;
            case ADMIN, SUPPORT -> ADMIN_NAME;
        };
    }

    private static PlatformException caseNotFound() {
        return new PlatformException(ErrorCode.NOT_FOUND, "Support case not found");
    }

    private Instant now() {
        return clock.instant();
    }
}
