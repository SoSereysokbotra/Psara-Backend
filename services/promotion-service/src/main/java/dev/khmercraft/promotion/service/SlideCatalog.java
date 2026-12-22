package dev.khmercraft.promotion.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.promotion.domain.PromotionSlide;
import dev.khmercraft.promotion.domain.SlidePlacement;
import dev.khmercraft.promotion.domain.SlideStatus;
import dev.khmercraft.promotion.repo.SlideRepository;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * The slides shoppers see (§20.9, P10-T7/T8): approved, inside their window, house or needing no
 * payment (BR-47), in admin order. {@code HERO} has no fallback; {@code BRAND_ADS} falls back to the
 * curated defaults in {@code promotion/default-brand-slides.json} (BR-49, Q-95).
 */
@Service
public class SlideCatalog {

    // TODO(decision): the legacy curated defaults name real brands. Default applied: served unchanged.
    // See docs/decisions/open-questions.md Q-95.
    private static final String DEFAULTS = "/promotion/default-brand-slides.json";

    private final SlideRepository slides;
    private final CampaignService campaigns;
    private final Clock clock;
    private final List<PublicSlide> brandDefaults;

    public SlideCatalog(SlideRepository slides, CampaignService campaigns, Clock clock, ObjectMapper json) {
        this.slides = slides;
        this.campaigns = campaigns;
        this.clock = clock;
        this.brandDefaults = loadDefaults(json);
    }

    /** One public slide; the curated defaults have no placement or store slug, as in legacy. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PublicSlide(
            String id,
            SlidePlacement placement,
            String theme,
            String badge,
            String title,
            String subtitle,
            String imageUrl,
            String targetType,
            String targetId,
            String targetUrl,
            String buttonText,
            String storeName,
            String storeSlug,
            @JsonProperty("isDefault") boolean isDefault) {

        static PublicSlide of(PromotionSlide slide) {
            return new PublicSlide(slide.getId().toString(), slide.getPlacement(), slide.getTheme(), slide.getBadge(),
                    slide.getTitle(), slide.getSubtitle(), slide.getImageUrl(), slide.getTargetType().name(),
                    slide.getTargetId(), slide.getTargetUrl(), slide.getButtonText(), slide.getStoreName(),
                    slide.getStoreSlug(), false);
        }
    }

    public List<PublicSlide> active(SlidePlacement placement) {
        campaigns.ensureDefault();
        Instant now = clock.instant();
        List<PublicSlide> live = slides.findForCarousel(placement, SlideStatus.APPROVED).stream()
                .filter(slide -> slide.isLive(now))
                .map(PublicSlide::of)
                .toList();
        if (!live.isEmpty() || placement == SlidePlacement.HERO) {
            return live;
        }
        return brandDefaults;
    }

    private static List<PublicSlide> loadDefaults(ObjectMapper json) {
        try (InputStream in = SlideCatalog.class.getResourceAsStream(DEFAULTS)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + DEFAULTS);
            }
            return List.copyOf(json.readValue(in, new TypeReference<List<PublicSlide>>() { }));
        } catch (IOException unreadable) {
            throw new UncheckedIOException("Unreadable " + DEFAULTS, unreadable);
        }
    }
}
