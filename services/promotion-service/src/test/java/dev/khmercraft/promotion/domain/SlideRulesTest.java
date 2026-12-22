package dev.khmercraft.promotion.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The slide state machine and live rule (P10-T3, P10-T7, BR-47, BR-48). */
class SlideRulesTest {

    private static final Instant NOW = Instant.parse("2026-12-25T05:00:00Z");
    private static final Instant BEFORE = NOW.minusSeconds(3_600);
    private static final Instant AFTER = NOW.plusSeconds(3_600);

    @ParameterizedTest
    @CsvSource({"DRAFT,true", "PENDING_APPROVAL,true", "APPROVED,false", "REJECTED,false", "PAUSED,false", "EXPIRED,false"})
    @DisplayName("BR-48: sellers edit and submit drafts and pending slides only")
    void sellerEdits(SlideStatus status, boolean allowed) {
        assertThat(SlideRules.sellerCanEdit(status)).isEqualTo(allowed);
        assertThat(SlideRules.sellerCanSubmit(status)).isEqualTo(allowed);
    }

    @Test
    void adminReviewsSubmittedSlidesAndHouseDrafts() {
        assertThat(SlideRules.adminCanReview(SlideStatus.DRAFT, false)).isFalse();
        assertThat(SlideRules.adminCanReview(SlideStatus.DRAFT, true)).isTrue();
        assertThat(SlideRules.adminCanReview(SlideStatus.PENDING_APPROVAL, false)).isTrue();
        assertThat(SlideRules.adminCanReview(SlideStatus.REJECTED, false)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
        "APPROVED, PAUSED, false, true",
        "PENDING_APPROVAL, PAUSED, false, false",
        "PAUSED, APPROVED, false, true",
        "DRAFT, APPROVED, false, false",
        "DRAFT, APPROVED, true, true",
        "REJECTED, APPROVED, false, false",
        "APPROVED, DRAFT, true, true",
        "PAUSED, DRAFT, true, true",
        "APPROVED, DRAFT, false, false",
        "PENDING_APPROVAL, DRAFT, true, false",
        "APPROVED, REJECTED, false, false",
        "APPROVED, EXPIRED, true, false",
    })
    void adminStatusTable(SlideStatus from, SlideStatus to, boolean house, boolean allowed) {
        assertThat(SlideRules.adminCanSet(from, to, house)).isEqualTo(allowed);
    }

    @Test
    void approvedAndPausedSlidesArePayableAndExpire() {
        assertThat(SlideRules.payable(SlideStatus.APPROVED)).isTrue();
        assertThat(SlideRules.payable(SlideStatus.PAUSED)).isTrue();
        assertThat(SlideRules.payable(SlideStatus.PENDING_APPROVAL)).isFalse();
        assertThat(SlideRules.payable(SlideStatus.REJECTED)).isFalse();
        assertThat(SlideRules.expires(SlideStatus.APPROVED, BEFORE, NOW)).isTrue();
        assertThat(SlideRules.expires(SlideStatus.PAUSED, BEFORE, NOW)).isTrue();
        assertThat(SlideRules.expires(SlideStatus.APPROVED, AFTER, NOW)).isFalse();
        assertThat(SlideRules.expires(SlideStatus.REJECTED, BEFORE, NOW)).isFalse();
        assertThat(SlideRules.expires(SlideStatus.EXPIRED, BEFORE, NOW)).isFalse();
    }

    @Test
    @DisplayName("BR-47: isPaid means 'no payment required' and is not inverted")
    void liveRuleDoesNotInvertIsPaid() {
        BigDecimal price = new BigDecimal("9.00");
        // A priced seller slide is live only once paid.
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, BEFORE, AFTER, false, false, price, NOW)).isFalse();
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, BEFORE, AFTER, false, true, price, NOW)).isTrue();
        // A free slide, and a house slide, need no payment.
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, BEFORE, AFTER, false, false, BigDecimal.ZERO, NOW)).isTrue();
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, BEFORE, AFTER, true, false, price, NOW)).isTrue();
        // Outside the window, or not approved, it is not live; the window includes both ends.
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, AFTER, AFTER.plusSeconds(60), true, true, price, NOW)).isFalse();
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, BEFORE.minusSeconds(60), BEFORE, true, true, price, NOW)).isFalse();
        assertThat(SlideRules.isLive(SlideStatus.APPROVED, NOW, NOW, true, true, price, NOW)).isTrue();
        assertThat(SlideRules.isLive(SlideStatus.PAUSED, BEFORE, AFTER, true, true, price, NOW)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/stores", "/products?category=Textiles", "/stores/angkor-silk", "/"})
    void acceptsSameSitePaths(String path) {
        assertThat(SlideRules.isSameSitePath(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example", "//evil.example", "/\\evil.example", "javascript:alert(1)",
        "stores", "/a b", "/x\\y"})
    @DisplayName("PROMO-6: external, protocol-relative and script targets are refused")
    void refusesOffSiteTargets(String path) {
        assertThat(SlideRules.isSameSitePath(path)).isFalse();
    }

    @Test
    void refusesNull() {
        assertThat(SlideRules.isSameSitePath(null)).isFalse();
    }

    @Test
    @DisplayName("PROMO-10: discount status is computed from the dates")
    void discountStatusAtReadTime() {
        assertThat(DiscountStatus.at(BEFORE.minusSeconds(60), BEFORE, NOW)).isEqualTo(DiscountStatus.EXPIRED);
        assertThat(DiscountStatus.at(AFTER, AFTER.plusSeconds(60), NOW)).isEqualTo(DiscountStatus.SCHEDULED);
        assertThat(DiscountStatus.at(BEFORE, AFTER, NOW)).isEqualTo(DiscountStatus.ACTIVE);
        assertThat(DiscountStatus.at(NOW, NOW, NOW)).isEqualTo(DiscountStatus.ACTIVE);
    }

    @Test
    void campaignThemesKeepTheirLegacyValues() {
        assertThat(CampaignTheme.parse("pchum-ben")).contains(CampaignTheme.PCHUM_BEN);
        assertThat(CampaignTheme.parse("PCHUM_BEN")).isEmpty();
        assertThat(CampaignTheme.WATER_FESTIVAL.value()).isEqualTo("water-festival");
    }
}
