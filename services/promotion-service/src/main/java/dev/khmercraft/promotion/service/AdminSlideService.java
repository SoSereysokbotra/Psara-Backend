package dev.khmercraft.promotion.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.promotion.domain.PromotionSlide;
import dev.khmercraft.promotion.domain.PromotionSlide.Creative;
import dev.khmercraft.promotion.domain.SlidePlacement;
import dev.khmercraft.promotion.domain.SlideRules;
import dev.khmercraft.promotion.domain.SlideStatus;
import dev.khmercraft.promotion.repo.SlideRepository;
import dev.khmercraft.security.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Admin slide management (§20.9): review, house slides, status, reorder and delete. Every change is audited. */
@Service
public class AdminSlideService {

    private static final String NOT_FOUND = "Promotion slide not found";
    /** People see Psara (ADR-0027). */
    static final String HOUSE_BRAND = "Psara";
    private static final Duration DEFAULT_HOUSE_LENGTH = Duration.ofDays(365);
    private static final int MAX_REORDER = 100;

    private final SlideRepository slides;
    private final ImageInput images;
    private final PromotionEvents events;
    private final PromotionAuditor auditor;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public AdminSlideService(SlideRepository slides, ImageInput images, PromotionEvents events, PromotionAuditor auditor,
            IdGenerator ids, Clock clock, PlatformTransactionManager transactionManager) {
        this.slides = slides;
        this.images = images;
        this.events = events;
        this.auditor = auditor;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record HouseSlideInput(String placement, String badge, String title, String subtitle, String imageUrl,
            String targetUrl, String buttonText, String theme, String startDate, String endDate, Boolean publish) {
    }

    /** A slide with whether shoppers see it right now. */
    public record AdminSlide(PromotionSlide slide, boolean isLive) {
    }

    /**
     * Every slide, or one status and/or placement, in carousel order. {@code ALL} or no status means
     * every status; an unknown status matches nothing, and an unknown placement is ignored (legacy).
     */
    public List<AdminSlide> list(String status, String placement) {
        SlideStatus statusFilter = null;
        if (status != null && !status.isBlank() && !"ALL".equals(status)) {
            statusFilter = Problems.parseEnum(SlideStatus.class, status);
            if (statusFilter == null) {
                return List.of();
            }
        }
        SlidePlacement placementFilter = Problems.parseEnum(SlidePlacement.class, placement);
        Instant now = clock.instant();
        return slides.findForAdmin(placementFilter, statusFilter).stream()
                .map(slide -> new AdminSlide(slide, slide.isLive(now)))
                .toList();
    }

    /** PROMO-5: a rejection needs a reason. A seller's draft is not reviewable ({@code 409 SLIDE_NOT_SUBMITTED}). */
    public PromotionSlide review(CurrentUser admin, UUID slideId, String status, String rejectionReason) {
        Problems problems = new Problems();
        SlideStatus decision = Problems.parseEnum(SlideStatus.class, status);
        if (decision != SlideStatus.APPROVED && decision != SlideStatus.REJECTED) {
            problems.add("status", "must be APPROVED or REJECTED");
        }
        String reason = problems.text("rejectionReason", rejectionReason, 500);
        if (decision == SlideStatus.REJECTED && reason == null) {
            problems.add("rejectionReason", "A rejection needs a reason the seller can act on");
        }
        problems.throwIfAny();

        return transaction.execute(tx -> {
            PromotionSlide slide = load(slideId);
            if (!SlideRules.adminCanReview(slide.getStatus(), slide.isHouse())) {
                throw new PlatformException(ErrorCode.SLIDE_NOT_SUBMITTED, "The seller has not submitted this slide yet");
            }
            Instant now = clock.instant();
            SlideStatus before = slide.getStatus();
            if (decision == SlideStatus.APPROVED && before != SlideStatus.APPROVED) {
                // A newly approved slide joins the end of its carousel.
                slide.place(slide.getPlacement(), slides.maxSortOrder(slide.getPlacement()) + 1);
            }
            slide.review(decision, reason, admin.id(), now);
            if (decision == SlideStatus.APPROVED) {
                events.approved(slide, now);
            } else {
                events.rejected(slide, now);
            }
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("from", before.name());
            detail.put("to", decision.name());
            if (reason != null) {
                detail.put("reason", reason);
            }
            auditor.record(admin.id(), "SLIDE_REVIEWED", slide.getId(), detail);
            return slide;
        });
    }

    /** A Psara slide: no store, no billing, live once published (default), for a year unless dated. */
    public PromotionSlide createHouse(CurrentUser admin, HouseSlideInput input) {
        Problems problems = new Problems();
        SlidePlacement placement = Problems.parseEnum(SlidePlacement.class, input.placement());
        if (placement == null) {
            problems.add("placement", "must be HERO or BRAND_ADS");
        }
        Creative creative = creative(problems, input, true);
        String targetUrl = targetUrl(problems, input.targetUrl(), true);
        String theme = problems.text("theme", input.theme(), 40);
        Instant start = PromotionTime.parse(problems, "startDate", input.startDate());
        Instant end = PromotionTime.parse(problems, "endDate", input.endDate());
        problems.throwIfAny();

        Instant now = clock.instant();
        Instant startDate = start != null ? start : now;
        Instant endDate = end != null ? end : startDate.plus(DEFAULT_HOUSE_LENGTH);
        if (!endDate.isAfter(startDate)) {
            throw Problems.single("endDate", "End date must be after the start date");
        }
        String imageUrl = images.store(admin.id(), "imageUrl", creative.imageUrl());
        return transaction.execute(tx -> {
            PromotionSlide slide = PromotionSlide.houseSlide(ids.nextId(), placement, slides.maxSortOrder(placement) + 1,
                    theme != null ? theme : "general",
                    new Creative(creative.badge() != null ? creative.badge() : HOUSE_BRAND.toUpperCase(Locale.ROOT),
                            creative.title(), Objects.requireNonNullElse(creative.subtitle(), ""), imageUrl,
                            creative.buttonText() != null ? creative.buttonText() : "Explore Now"),
                    targetUrl, startDate, endDate, !Boolean.FALSE.equals(input.publish()), HOUSE_BRAND, clock.instant());
            slides.save(slide);
            auditor.record(admin.id(), "HOUSE_SLIDE_CREATED", slide.getId(), Map.of("placement", placement.name()));
            return slide;
        });
    }

    /**
     * Content fields change on house slides only; placement and schedule on any slide (legacy
     * adminUpdateSlide). A new placement puts the slide at the end of that carousel.
     */
    public PromotionSlide update(CurrentUser admin, UUID slideId, HouseSlideInput input) {
        Problems problems = new Problems();
        SlidePlacement placement = null;
        if (input.placement() != null) {
            placement = Problems.parseEnum(SlidePlacement.class, input.placement());
            if (placement == null) {
                problems.add("placement", "must be HERO or BRAND_ADS");
            }
        }
        Creative creative = creative(problems, input, false);
        String targetUrl = targetUrl(problems, input.targetUrl(), false);
        String theme = problems.text("theme", input.theme(), 40);
        Instant start = PromotionTime.parse(problems, "startDate", input.startDate());
        Instant end = PromotionTime.parse(problems, "endDate", input.endDate());
        problems.throwIfAny();

        PromotionSlide current = slides.findById(slideId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, NOT_FOUND));
        String imageUrl = current.isHouse() ? images.store(admin.id(), "imageUrl", creative.imageUrl()) : null;
        SlidePlacement newPlacement = placement;
        return transaction.execute(tx -> {
            PromotionSlide slide = load(slideId);
            if (slide.isHouse()) {
                slide.editHouseContent(new Creative(creative.badge(), creative.title(), creative.subtitle(), imageUrl,
                        creative.buttonText()), theme, targetUrl);
            }
            if (newPlacement != null && newPlacement != slide.getPlacement()) {
                slide.place(newPlacement, slides.maxSortOrder(newPlacement) + 1);
            }
            Instant newStart = start != null ? start : slide.getStartDate();
            Instant newEnd = end != null ? end : slide.getEndDate();
            if (!newEnd.isAfter(newStart)) {
                throw Problems.single("endDate", "End date must be after the start date");
            }
            slide.setWindow(newStart, newEnd);
            slide.touch(clock.instant());
            auditor.record(admin.id(), "SLIDE_UPDATED", slide.getId(), Map.of("house", slide.isHouse()));
            return slide;
        });
    }

    /** Pause, resume, and for house slides draft/publish ({@code 409 INVALID_SLIDE_TRANSITION} otherwise). */
    public PromotionSlide setStatus(CurrentUser admin, UUID slideId, String status) {
        SlideStatus target = Problems.parseEnum(SlideStatus.class, status);
        if (target != SlideStatus.APPROVED && target != SlideStatus.PAUSED && target != SlideStatus.DRAFT) {
            throw Problems.single("status", "must be APPROVED, PAUSED or DRAFT");
        }
        return transaction.execute(tx -> {
            PromotionSlide slide = load(slideId);
            SlideStatus before = slide.getStatus();
            if (!SlideRules.adminCanSet(before, target, slide.isHouse())) {
                throw new PlatformException(ErrorCode.INVALID_SLIDE_TRANSITION,
                        "A " + before.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " slide cannot be set to "
                                + target.name().toLowerCase(Locale.ROOT));
            }
            slide.moveTo(target, clock.instant());
            auditor.record(admin.id(), "SLIDE_STATUS_SET", slide.getId(), Map.of("from", before.name(), "to", target.name()));
            return slide;
        });
    }

    public void delete(CurrentUser admin, UUID slideId) {
        transaction.executeWithoutResult(tx -> {
            PromotionSlide slide = load(slideId);
            slides.delete(slide);
            auditor.record(admin.id(), "SLIDE_DELETED", slide.getId(), Map.of("title", slide.getTitle()));
        });
    }

    /**
     * Persists a carousel's order: {@code ids} is the whole new sequence, first shown first. All or
     * nothing: an unknown or repeated id is {@code 422} and no slide moves.
     */
    public List<AdminSlide> reorder(CurrentUser admin, String placement, List<String> ids) {
        Problems problems = new Problems();
        SlidePlacement target = Problems.parseEnum(SlidePlacement.class, placement);
        if (target == null) {
            problems.add("placement", "must be HERO or BRAND_ADS");
        }
        List<UUID> order = new ArrayList<>();
        if (ids == null || ids.isEmpty() || ids.size() > MAX_REORDER) {
            problems.add("ids", "must list 1 to " + MAX_REORDER + " slide ids");
        } else {
            for (String id : ids) {
                UUID parsed = SlideService.uuid(new Problems(), "ids", id, true);
                if (parsed == null) {
                    problems.add("ids", "Unknown slide id in order");
                }
                order.add(parsed);
            }
            Set<UUID> distinct = new LinkedHashSet<>(order);
            if (distinct.size() != order.size()) {
                problems.add("ids", "must not repeat a slide");
            }
        }
        problems.throwIfAny();

        transaction.executeWithoutResult(tx -> {
            Map<UUID, PromotionSlide> found = slides.findAllByIdForUpdate(order).stream()
                    .collect(Collectors.toMap(PromotionSlide::getId, Function.identity(), (a, b) -> a, HashMap::new));
            if (found.size() != order.size()) {
                throw Problems.single("ids", "Unknown slide id in order");
            }
            Instant now = clock.instant();
            for (int index = 0; index < order.size(); index++) {
                PromotionSlide slide = found.get(order.get(index));
                slide.place(target, index + 1);
                slide.touch(now);
            }
            auditor.record(admin.id(), "SLIDES_REORDERED", null, Map.of("placement", target.name(), "ids",
                    order.stream().map(UUID::toString).toList()));
        });
        return list("ALL", target.name());
    }

    private PromotionSlide load(UUID slideId) {
        return slides.findByIdForUpdate(slideId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, NOT_FOUND));
    }

    /** The legacy house-slide schema: title 2-120, subtitle up to 240, badge and button up to 40. */
    private static Creative creative(Problems problems, HouseSlideInput input, boolean create) {
        String title = create || input.title() != null ? problems.required("title", input.title(), 2, 120) : null;
        String image = Problems.trimToNull(input.imageUrl());
        if (create && image == null) {
            problems.add("imageUrl", "A slide needs an image");
        } else if (input.imageUrl() != null && image == null) {
            problems.add("imageUrl", "A slide needs an image");
        }
        ImageInput.check(problems, "imageUrl", image);
        String subtitle = input.subtitle() == null ? null
                : Objects.requireNonNullElse(problems.text("subtitle", input.subtitle(), 240), "");
        return new Creative(problems.text("badge", input.badge(), 40), title, subtitle, image,
                problems.text("buttonText", input.buttonText(), 40));
    }

    /** §20.9: a path on this site, never an external or protocol-relative URL (PROMO-6). */
    private static String targetUrl(Problems problems, String value, boolean required) {
        String trimmed = problems.text("targetUrl", value, 500);
        if (trimmed == null) {
            if (required || value != null) {
                problems.add("targetUrl", "is required");
            }
            return null;
        }
        if (!SlideRules.isSameSitePath(trimmed)) {
            problems.add("targetUrl", "Use a path on this site, like /stores or /products?category=Textiles");
        }
        return trimmed;
    }
}
