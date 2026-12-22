package dev.khmercraft.promotion.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.promotion.client.PaymentClient;
import dev.khmercraft.promotion.client.PaymentClient.SlidePayment;
import dev.khmercraft.promotion.client.StoreClient;
import dev.khmercraft.promotion.client.StoreClient.StoreSummary;
import dev.khmercraft.promotion.domain.CampaignTheme;
import dev.khmercraft.promotion.domain.PromotionCampaign;
import dev.khmercraft.promotion.domain.PromotionSlide;
import dev.khmercraft.promotion.domain.PromotionSlide.Creative;
import dev.khmercraft.promotion.domain.PromotionSlide.StoreRef;
import dev.khmercraft.promotion.domain.PromotionSlide.Terms;
import dev.khmercraft.promotion.domain.SlidePricer;
import dev.khmercraft.promotion.domain.SlideRules;
import dev.khmercraft.promotion.domain.SlideStatus;
import dev.khmercraft.promotion.domain.SlideTargetType;
import dev.khmercraft.promotion.repo.SlideRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A seller's slides (§20.9): apply, edit, submit, delete, pay, and the payment settlement. */
@Service
public class SlideService {

    private static final Logger log = LoggerFactory.getLogger(SlideService.class);
    private static final String SLIDE_NOT_FOUND = "Advertisement slide not found";
    private static final int MAX_DAYS = 365;
    private static final String DEFAULT_TITLE = "Untitled Campaign Draft";
    private static final String DEFAULT_BUTTON = "Explore Now";

    /** How a slide gets paid (Q-09): through PayWay, or the legacy shortcut that charges nothing. */
    public enum PaymentMode { PAYWAY, LEGACY_NO_CHARGE }

    private final SlideRepository slides;
    private final CampaignService campaigns;
    private final StoreClient stores;
    private final PaymentClient payments;
    private final ImageInput images;
    private final PromotionEvents events;
    private final IdGenerator ids;
    private final Clock clock;
    private final PaymentMode paymentMode;
    private final TransactionTemplate transaction;

    public SlideService(SlideRepository slides, CampaignService campaigns, StoreClient stores, PaymentClient payments,
            ImageInput images, PromotionEvents events, IdGenerator ids, Clock clock,
            @Value("${khmercraft.promotion.slide-payment:PAYWAY}") PaymentMode paymentMode,
            PlatformTransactionManager transactionManager) {
        this.slides = slides;
        this.campaigns = campaigns;
        this.stores = stores;
        this.payments = payments;
        this.images = images;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
        this.paymentMode = paymentMode;
        this.transaction = new TransactionTemplate(transactionManager);
        if (paymentMode == PaymentMode.LEGACY_NO_CHARGE) {
            log.warn("Slide payment runs in LEGACY_NO_CHARGE mode: POST /slides/{{id}}/pay marks slides paid without "
                    + "charging. Never use this in production (BR-47, Q-09).");
        }
    }

    public record ApplyInput(String storeId, String campaignId, String badge, String title, String subtitle,
            String imageUrl, String targetType, String targetId, String buttonText, String startDate, Integer days,
            Boolean isDraft, String status) {
    }

    public record EditInput(String title, String subtitle, String imageUrl, String targetType, String targetId,
            String startDate, Integer days, String status) {
    }

    /** The slide after {@code pay}, and the PayWay QR when a charge was opened (null otherwise). */
    public record PayResult(PromotionSlide slide, SlidePayment payment) {
    }

    // ------------------------------------------------------------------ apply

    public PromotionSlide apply(CurrentUser caller, ApplyInput input) {
        Problems problems = new Problems();
        UUID storeId = uuid(problems, "storeId", input.storeId(), true);
        UUID campaignId = uuid(problems, "campaignId", input.campaignId(), false);
        String title = problems.text("title", input.title(), 200);
        String badge = problems.text("badge", input.badge(), 40);
        String subtitle = problems.text("subtitle", input.subtitle(), 300);
        String buttonText = problems.text("buttonText", input.buttonText(), 80);
        String image = Problems.trimToNull(input.imageUrl());
        ImageInput.check(problems, "imageUrl", image);
        SlideTargetType targetType = targetType(problems, input.targetType());
        String targetId = problems.text("targetId", input.targetId(), 120);
        Instant start = PromotionTime.parse(problems, "startDate", input.startDate());
        int days = days(problems, input.days());
        if (input.status() != null && !"DRAFT".equals(input.status()) && !"PENDING_APPROVAL".equals(input.status())) {
            problems.add("status", "must be DRAFT or PENDING_APPROVAL");
        }
        problems.throwIfAny();

        StoreSummary store = stores.find(storeId)
                .filter(found -> caller.id().equals(found.ownerId()))
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "Store not found or unauthorized"));
        Terms terms = campaigns.find(campaignId)
                .map(SlideService::terms)
                .orElseGet(() -> new Terms(null, null, CampaignTheme.GENERAL.value(), SlidePricer.DEFAULT_FREE_DAYS,
                        SlidePricer.DEFAULT_DAILY_RATE));
        String imageUrl = images.store(caller.id(), "imageUrl", image);
        boolean draft = Boolean.TRUE.equals(input.isDraft()) || "DRAFT".equals(input.status());

        return transaction.execute(tx -> {
            Instant now = clock.instant();
            PromotionSlide slide = PromotionSlide.sellerSlide(ids.nextId(),
                    new StoreRef(store.id(), store.name(), store.slug(), caller.id()), terms,
                    new Creative(badge != null ? badge : defaultBadge(terms.theme()), title != null ? title : DEFAULT_TITLE,
                            subtitle != null ? subtitle : "", imageUrl != null ? imageUrl : "",
                            buttonText != null ? buttonText : DEFAULT_BUTTON),
                    targetType != null ? targetType : SlideTargetType.STORE,
                    targetId != null ? targetId : String.valueOf(store.id()),
                    start != null ? start : now, days, draft, now);
            slides.save(slide);
            if (slide.getStatus() == SlideStatus.PENDING_APPROVAL) {
                events.submitted(slide, now);
            }
            return slide;
        });
    }

    private static Terms terms(PromotionCampaign campaign) {
        return new Terms(campaign.getId(), campaign.getTitle(), campaign.getTheme().value(), campaign.slideFreeDays(),
                campaign.getDailyRate());
    }

    private static String defaultBadge(String theme) {
        return CampaignTheme.PCHUM_BEN.value().equals(theme) ? "PCHUM BEN" : "FEATURED";
    }

    public List<PromotionSlide> mine(CurrentUser caller) {
        return slides.findBySellerUserIdOrderByCreatedAtDesc(caller.id());
    }

    // ------------------------------------------------------------------ edit, submit, delete

    /** BR-48: only drafts and pending slides; a status may move between those two only (Q-89). */
    public PromotionSlide edit(CurrentUser caller, UUID slideId, EditInput input) {
        Problems problems = new Problems();
        String title = problems.text("title", input.title(), 200);
        String subtitle = input.subtitle() == null ? null : Objects.requireNonNullElse(problems.text("subtitle", input.subtitle(), 300), "");
        String image = input.imageUrl() == null ? null : Objects.requireNonNullElse(Problems.trimToNull(input.imageUrl()), "");
        if (image != null && !image.isEmpty()) {
            ImageInput.check(problems, "imageUrl", image);
        }
        SlideTargetType targetType = targetType(problems, input.targetType());
        String targetId = problems.text("targetId", input.targetId(), 120);
        Instant start = PromotionTime.parse(problems, "startDate", input.startDate());
        Integer days = input.days() == null ? null : days(problems, input.days());
        SlideStatus status = null;
        if (input.status() != null) {
            status = Problems.parseEnum(SlideStatus.class, input.status());
            if (status != SlideStatus.DRAFT && status != SlideStatus.PENDING_APPROVAL) {
                problems.add("status", "must be DRAFT or PENDING_APPROVAL");
            }
        }
        problems.throwIfAny();

        PromotionSlide current = owned(caller, slideId, SLIDE_NOT_FOUND);
        requireEditable(current);
        String imageUrl = image == null || image.isEmpty() ? image : images.store(caller.id(), "imageUrl", image);
        SlideStatus newStatus = status;

        return transaction.execute(tx -> {
            Instant now = clock.instant();
            PromotionSlide slide = lockOwned(caller, slideId, SLIDE_NOT_FOUND);
            requireEditable(slide);
            if (title != null) {
                slide.editTitle(title);
            }
            if (subtitle != null) {
                slide.editSubtitle(subtitle);
            }
            if (imageUrl != null) {
                slide.editImageUrl(imageUrl);
            }
            if (targetType != null || targetId != null) {
                slide.retarget(targetType != null ? targetType : slide.getTargetType(),
                        targetId != null ? targetId : slide.getTargetId());
            }
            if (start != null) {
                slide.moveStart(start, now);
            }
            if (days != null) {
                slide.reschedule(days, now);
            }
            if (newStatus != null && newStatus != slide.getStatus()) {
                slide.moveTo(newStatus, now);
                if (newStatus == SlideStatus.PENDING_APPROVAL) {
                    events.submitted(slide, now);
                }
            }
            slide.touch(now);
            return slide;
        });
    }

    public PromotionSlide submit(CurrentUser caller, UUID slideId) {
        return transaction.execute(tx -> {
            PromotionSlide slide = lockOwned(caller, slideId, SLIDE_NOT_FOUND);
            if (slide.getTitle() == null || slide.getTitle().isBlank()) {
                throw new PlatformException(ErrorCode.MISSING_TITLE, "Advertisement title is required before submitting");
            }
            if (!SlideRules.sellerCanSubmit(slide.getStatus())) {
                throw cannotEdit();
            }
            if (slide.getStatus() == SlideStatus.DRAFT) {
                Instant now = clock.instant();
                slide.moveTo(SlideStatus.PENDING_APPROVAL, now);
                events.submitted(slide, now);
            }
            return slide;
        });
    }

    public void delete(CurrentUser caller, UUID slideId) {
        transaction.executeWithoutResult(tx -> slides.delete(lockOwned(caller, slideId, SLIDE_NOT_FOUND)));
    }

    // ------------------------------------------------------------------ payment

    /**
     * PAYWAY: opens a charge for the slide's price; {@code isPaid} stays false until
     * {@code payment.succeeded.v1}. A slide that needs no payment, or is already paid, comes back
     * unchanged. LEGACY_NO_CHARGE: the legacy shortcut (non-production only, Q-09).
     */
    public PayResult pay(CurrentUser caller, UUID slideId) {
        // TODO(decision): pay is allowed only for APPROVED/PAUSED slides and returns the slide plus a PayWay QR.
        // Default applied: 409 SLIDE_NOT_PAYABLE otherwise. See docs/decisions/open-questions.md Q-88.
        PromotionSlide current = owned(caller, slideId, "Promotion slide not found");
        if (paymentMode == PaymentMode.LEGACY_NO_CHARGE) {
            return new PayResult(transaction.execute(tx -> {
                PromotionSlide slide = lockOwned(caller, slideId, "Promotion slide not found");
                Instant now = clock.instant();
                slide.markPaid(null, now, now);
                return slide;
            }), null);
        }
        if (current.isPaid() || current.getTotalPrice().signum() == 0) {
            return new PayResult(current, null);
        }
        if (!SlideRules.payable(current.getStatus())) {
            throw new PlatformException(ErrorCode.SLIDE_NOT_PAYABLE, "Only an approved slide can be paid");
        }
        SlidePayment payment = payments.open(current.getId(), caller.id(), current.getTotalPrice(), current.getTitle());
        PromotionSlide slide = transaction.execute(tx -> {
            PromotionSlide locked = lockOwned(caller, slideId, "Promotion slide not found");
            if (!locked.isPaid()) {
                locked.paymentStarted(payment.paymentId(), clock.instant());
            }
            return locked;
        });
        return new PayResult(slide, payment);
    }

    /**
     * Applies a settled slide payment once (BR-47): sets {@code isPaid} and {@code paidAt}. A payment
     * below the slide's price is logged and ignored rather than marking it paid.
     */
    public void settle(UUID slideId, UUID paymentId, BigDecimal amount, Instant paidAt) {
        transaction.executeWithoutResult(tx -> {
            PromotionSlide slide = slides.findByIdForUpdate(slideId).orElse(null);
            if (slide == null) {
                log.warn("Settled payment {} names unknown slide {}", paymentId, slideId);
                return;
            }
            if (slide.isPaid()) {
                return;
            }
            if (amount == null || amount.compareTo(slide.getTotalPrice()) < 0) {
                log.error("Payment {} of {} does not cover slide {} priced {}", paymentId, amount, slideId,
                        slide.getTotalPrice());
                return;
            }
            Instant now = clock.instant();
            slide.markPaid(paymentId, paidAt != null ? paidAt : now, now);
        });
    }

    // ------------------------------------------------------------------ helpers

    private PromotionSlide owned(CurrentUser caller, UUID slideId, String message) {
        return slides.findById(slideId)
                .filter(slide -> slide.ownedBy(caller.id()))
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, message));
    }

    private PromotionSlide lockOwned(CurrentUser caller, UUID slideId, String message) {
        return slides.findByIdForUpdate(slideId)
                .filter(slide -> slide.ownedBy(caller.id()))
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, message));
    }

    private static void requireEditable(PromotionSlide slide) {
        if (!SlideRules.sellerCanEdit(slide.getStatus())) {
            throw cannotEdit();
        }
    }

    private static PlatformException cannotEdit() {
        return new PlatformException(ErrorCode.CANNOT_EDIT,
                "Cannot edit an advertisement that has already been approved or rejected");
    }

    static UUID uuid(Problems problems, String field, String value, boolean required) {
        String trimmed = Problems.trimToNull(value);
        if (trimmed == null) {
            if (required) {
                problems.add(field, "is required");
            }
            return null;
        }
        try {
            return UUID.fromString(trimmed);
        } catch (IllegalArgumentException malformed) {
            problems.add(field, "must be a UUID");
            return null;
        }
    }

    private static SlideTargetType targetType(Problems problems, String value) {
        if (value == null) {
            return null;
        }
        SlideTargetType type = Problems.parseEnum(SlideTargetType.class, value);
        if (type == null) {
            problems.add("targetType", "must be STORE or PRODUCT");
        }
        return type;
    }

    /** BR-46: at least 1, default 7; a year at most (Q-90). */
    private static int days(Problems problems, Integer days) {
        // TODO(decision): legacy coerced any value. Default applied: 1-365, else 422. See open-questions.md Q-90.
        if (days == null) {
            return SlidePricer.DEFAULT_DAYS;
        }
        if (days < 1 || days > MAX_DAYS) {
            problems.add("days", "must be between 1 and " + MAX_DAYS);
            return SlidePricer.DEFAULT_DAYS;
        }
        return days;
    }
}
