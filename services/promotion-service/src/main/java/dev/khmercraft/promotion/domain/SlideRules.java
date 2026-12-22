package dev.khmercraft.promotion.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The slide state machine and the live rule (P10-T3, P10-T7):
 * {@code DRAFT → PENDING_APPROVAL → APPROVED | REJECTED}, {@code APPROVED ⇄ PAUSED}, and
 * {@code APPROVED | PAUSED → EXPIRED} once the window has passed.
 */
public final class SlideRules {

    /** A same-site path: one leading slash, never {@code //host}, no backslash, no whitespace (§20.9, Q-93). */
    private static final Pattern SAME_SITE_PATH = Pattern.compile("^/(?![/\\\\])[^\\s\\\\]*$");
    private static final Set<SlideStatus> SELLER_EDITABLE = EnumSet.of(SlideStatus.DRAFT, SlideStatus.PENDING_APPROVAL);
    private static final Set<SlideStatus> PAYABLE = EnumSet.of(SlideStatus.APPROVED, SlideStatus.PAUSED);
    private static final Set<SlideStatus> EXPIRABLE = EnumSet.of(SlideStatus.APPROVED, SlideStatus.PAUSED);

    private SlideRules() {
    }

    /** BR-48: approved and rejected slides (and every later state) are not the seller's to edit. */
    public static boolean sellerCanEdit(SlideStatus status) {
        return SELLER_EDITABLE.contains(status);
    }

    /** A seller (re)submits a draft; submitting a pending slide again changes nothing (Q-89). */
    public static boolean sellerCanSubmit(SlideStatus status) {
        return SELLER_EDITABLE.contains(status);
    }

    /** An admin reviews anything a seller has submitted; a seller's draft is not yet theirs to judge. */
    public static boolean adminCanReview(SlideStatus status, boolean isHouse) {
        return status != SlideStatus.DRAFT || isHouse;
    }

    /**
     * The legacy {@code setSlideStatus} table: pause an approved slide, resume a paused one, and for
     * house slides also move between draft and published.
     */
    public static boolean adminCanSet(SlideStatus from, SlideStatus to, boolean isHouse) {
        return switch (to) {
            case PAUSED -> from == SlideStatus.APPROVED;
            case APPROVED -> from == SlideStatus.PAUSED || (isHouse && from == SlideStatus.DRAFT);
            case DRAFT -> isHouse && (from == SlideStatus.APPROVED || from == SlideStatus.PAUSED);
            default -> false;
        };
    }

    /** A seller pays for an approved slide (paused ones too); drafts and rejected slides are not payable. */
    public static boolean payable(SlideStatus status) {
        return PAYABLE.contains(status);
    }

    public static boolean expires(SlideStatus status, Instant endDate, Instant now) {
        return EXPIRABLE.contains(status) && endDate.isBefore(now);
    }

    /**
     * BR-47: live when approved, inside its window, and a house slide or one that needs no payment.
     * {@code isPaid} means "no payment required"; it is not inverted here.
     */
    public static boolean isLive(
            SlideStatus status, Instant startDate, Instant endDate, boolean isHouse, boolean isPaid, BigDecimal totalPrice,
            Instant now) {
        return status == SlideStatus.APPROVED
                && !startDate.isAfter(now)
                && !endDate.isBefore(now)
                && (isHouse || isPaid || totalPrice.signum() == 0);
    }

    public static boolean isSameSitePath(String value) {
        return value != null && SAME_SITE_PATH.matcher(value).matches();
    }
}
