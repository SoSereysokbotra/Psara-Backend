package dev.khmercraft.promotion.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.promotion.domain.CampaignStatus;
import dev.khmercraft.promotion.domain.CampaignTheme;
import dev.khmercraft.promotion.domain.PromotionCampaign;
import dev.khmercraft.promotion.domain.SlidePricer;
import dev.khmercraft.promotion.repo.CampaignRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Campaigns (§20.9): the public list, and admin create and edit. */
@Service
public class CampaignService {

    private static final String NOT_FOUND = "Campaign not found";
    private static final String DEFAULT_KICKER = "SEASONAL SPECIAL";
    private static final Duration DEFAULT_CAMPAIGN_LENGTH = Duration.ofDays(60);

    private final CampaignRepository campaigns;
    private final ImageInput images;
    private final PromotionAuditor auditor;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public CampaignService(CampaignRepository campaigns, ImageInput images, PromotionAuditor auditor, IdGenerator ids,
            Clock clock, PlatformTransactionManager transactionManager) {
        this.campaigns = campaigns;
        this.images = images;
        this.auditor = auditor;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record CampaignInput(String title, String theme, String kicker, String description, String bannerImage,
            String startDate, String endDate, Boolean isFree, BigDecimal dailyRate, String status) {
    }

    /** Newest first. An empty table gets the legacy Pchum Ben campaign first (Q-99). */
    public List<PromotionCampaign> list() {
        ensureDefault();
        return campaigns.findAllByOrderByCreatedAtDesc();
    }

    public Optional<PromotionCampaign> find(UUID id) {
        return id == null ? Optional.empty() : campaigns.findById(id);
    }

    /** Seeds the legacy default campaign into an empty table, once across replicas. */
    public void ensureDefault() {
        if (campaigns.count() > 0) {
            return;
        }
        transaction.executeWithoutResult(tx -> {
            campaigns.lockSeed();
            if (campaigns.count() > 0) {
                return;
            }
            Instant now = clock.instant();
            campaigns.save(new PromotionCampaign(ids.nextId(), null, "Pchum Ben Festival Special 2026",
                    CampaignTheme.PCHUM_BEN, "PCHUM BEN CELEBRATION",
                    "Celebrate the ancestral holiday with artisanal Cambodian crafts, lotus offerings, and temple gifts. "
                            + "Featured on the marketplace homepage.",
                    null, now, now.plus(DEFAULT_CAMPAIGN_LENGTH), true, SlidePricer.DEFAULT_FREE_DAYS,
                    SlidePricer.DEFAULT_DAILY_RATE, CampaignStatus.ACTIVE, now));
        });
    }

    /**
     * Legacy rule: a free campaign is created with a daily rate of 0, so its slides cost nothing;
     * a paid one defaults to 3 (Q-92).
     */
    public PromotionCampaign create(CurrentUser admin, CampaignInput input) {
        Problems problems = new Problems();
        String title = problems.required("title", input.title(), 1, 200);
        String description = problems.required("description", input.description(), 1, 5_000);
        String kicker = problems.text("kicker", input.kicker(), 80);
        CampaignTheme theme = theme(problems, input.theme());
        String banner = Problems.trimToNull(input.bannerImage());
        ImageInput.check(problems, "bannerImage", banner);
        Instant start = PromotionTime.parse(problems, "startDate", input.startDate());
        Instant end = PromotionTime.parse(problems, "endDate", input.endDate());
        if (Problems.trimToNull(input.startDate()) == null) {
            problems.add("startDate", "is required");
        }
        if (Problems.trimToNull(input.endDate()) == null) {
            problems.add("endDate", "is required");
        }
        if (start != null && end != null && !end.isAfter(start)) {
            problems.add("endDate", "must be after the start date");
        }
        rate(problems, input.dailyRate());
        problems.throwIfAny();

        boolean free = input.isFree() == null || input.isFree();
        BigDecimal rate = free ? BigDecimal.ZERO : Objects.requireNonNullElse(input.dailyRate(), SlidePricer.DEFAULT_DAILY_RATE);
        String bannerUrl = images.store(admin.id(), "bannerImage", banner);
        return transaction.execute(tx -> {
            Instant now = clock.instant();
            PromotionCampaign campaign = campaigns.save(new PromotionCampaign(ids.nextId(), null, title,
                    theme == null ? CampaignTheme.PCHUM_BEN : theme, kicker == null ? DEFAULT_KICKER : kicker,
                    description, bannerUrl, start, end, free, SlidePricer.DEFAULT_FREE_DAYS, rate, CampaignStatus.ACTIVE,
                    now));
            auditor.record(admin.id(), "CAMPAIGN_CREATED", campaign.getId(), Map.of("title", title));
            return campaign;
        });
    }

    public PromotionCampaign update(CurrentUser admin, UUID id, CampaignInput input) {
        Problems problems = new Problems();
        String title = input.title() == null ? null : problems.required("title", input.title(), 1, 200);
        String description = input.description() == null ? null : problems.required("description", input.description(), 1, 5_000);
        String kicker = problems.text("kicker", input.kicker(), 80);
        CampaignTheme theme = theme(problems, input.theme());
        CampaignStatus status = null;
        if (input.status() != null) {
            status = Problems.parseEnum(CampaignStatus.class, input.status());
            if (status == null) {
                problems.add("status", "must be ACTIVE, ARCHIVED or UPCOMING");
            }
        }
        rate(problems, input.dailyRate());
        problems.throwIfAny();
        CampaignStatus newStatus = status;
        return transaction.execute(tx -> {
            PromotionCampaign campaign = campaigns.findById(id)
                    .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, NOT_FOUND));
            campaign.edit(title, theme, kicker, description, newStatus, input.isFree(), input.dailyRate(), clock.instant());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("title", campaign.getTitle());
            detail.put("status", campaign.getStatus().name());
            auditor.record(admin.id(), "CAMPAIGN_UPDATED", campaign.getId(), detail);
            return campaign;
        });
    }

    private static CampaignTheme theme(Problems problems, String value) {
        if (value == null) {
            return null;
        }
        Optional<CampaignTheme> theme = CampaignTheme.parse(value.trim());
        if (theme.isEmpty()) {
            problems.add("theme", "must be pchum-ben, water-festival, khmer-new-year, local-pride or general");
        }
        return theme.orElse(null);
    }

    private static void rate(Problems problems, BigDecimal rate) {
        if (rate != null && (rate.signum() < 0 || rate.scale() > 2 && rate.stripTrailingZeros().scale() > 2)) {
            problems.add("dailyRate", "must be a non-negative amount with at most 2 decimals");
        }
    }
}
