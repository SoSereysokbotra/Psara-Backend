package dev.khmercraft.admin.service;

import dev.khmercraft.admin.client.UpstreamUnavailableException;
import dev.khmercraft.admin.client.Upstreams;
import dev.khmercraft.admin.client.Upstreams.MonthRevenue;
import dev.khmercraft.admin.client.Upstreams.SlideStats;
import dev.khmercraft.admin.client.Upstreams.StoreStats;
import dev.khmercraft.admin.client.Upstreams.SubscriptionStats;
import dev.khmercraft.admin.client.Upstreams.UserStats;
import dev.khmercraft.admin.domain.AdminViews.Buyers;
import dev.khmercraft.admin.domain.AdminViews.ExpiringStore;
import dev.khmercraft.admin.domain.AdminViews.Overview;
import dev.khmercraft.admin.domain.AdminViews.Requests;
import dev.khmercraft.admin.domain.AdminViews.Revenue;
import dev.khmercraft.admin.domain.AdminViews.Sellers;
import dev.khmercraft.admin.domain.AdminViews.SeriesPoint;
import dev.khmercraft.admin.domain.AdminViews.Slides;
import dev.khmercraft.admin.domain.AdminViews.Subscriptions;
import dev.khmercraft.admin.domain.MarketMonths;
import dev.khmercraft.admin.domain.Plans;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

/**
 * {@code GET /api/admin/overview} (§20.13, legacy {@code getOverview}): accounts from auth, stores, billing and
 * applications from store, subscription revenue and prices from payment, slides from promotion. The four calls run
 * at the same time; a service that does not answer leaves its fields null and is named in {@code degraded} (Q-123).
 * A complete answer is kept 60 seconds (P12-T12); a degraded one is not kept.
 */
@Service
public class AdminOverviewService {

    public static final Duration CACHE_FOR = Duration.ofSeconds(60);

    private final Upstreams upstreams;
    private final ExecutorService executor;
    private final Clock clock;
    private final AtomicReference<Cached> cache = new AtomicReference<>();

    public AdminOverviewService(Upstreams upstreams, ExecutorService adminUpstreamExecutor, Clock clock) {
        this.upstreams = upstreams;
        this.executor = adminUpstreamExecutor;
        this.clock = clock;
    }

    private record Cached(Instant at, Overview<BigDecimal> overview) {
    }

    public Overview<BigDecimal> overview() {
        Instant now = clock.instant();
        Cached cached = cache.get();
        if (cached != null && now.isBefore(cached.at().plus(CACHE_FOR))) {
            return cached.overview();
        }
        Overview<BigDecimal> overview = compose(now);
        if (overview.degraded().isEmpty()) {
            cache.set(new Cached(now, overview));
        }
        return overview;
    }

    // TODO(decision): Q-123 the overview fields and their sources. Default applied: the legacy getOverview shape,
    // composed live from auth, store, payment and promotion, degraded sections null. See open-questions.md.
    private Overview<BigDecimal> compose(Instant now) {
        MarketMonths months = MarketMonths.at(now);
        CompletableFuture<Optional<UserStats>> users = ask(() -> upstreams.userStats(months.monthStart()));
        CompletableFuture<Optional<StoreStats>> stores =
                ask(() -> upstreams.storeStats(months.monthStart(), months.seriesStart()));
        CompletableFuture<Optional<SubscriptionStats>> payments =
                ask(() -> upstreams.subscriptionStats(months.monthStart(), months.seriesStart()));
        CompletableFuture<Optional<SlideStats>> slides = ask(upstreams::slideStats);

        UserStats u = users.join().orElse(null);
        StoreStats s = stores.join().orElse(null);
        SubscriptionStats p = payments.join().orElse(null);
        SlideStats sl = slides.join().orElse(null);
        List<String> degraded = new ArrayList<>();
        addIfMissing(degraded, u, "users");
        addIfMissing(degraded, s, "stores");
        addIfMissing(degraded, p, "payments");
        addIfMissing(degraded, sl, "slides");

        Sellers sellers = new Sellers(get(u, UserStats::sellerAccounts), get(u, UserStats::sellersSince),
                get(u, UserStats::suspendedSellers), get(s, StoreStats::stores), get(s, StoreStats::storesSince),
                get(s, StoreStats::onboarded), get(s, StoreStats::verified));
        Buyers buyers = u == null ? null : new Buyers(u.buyerAccounts(), u.buyersSince());
        Revenue<BigDecimal> revenue = p == null ? null : new Revenue<>(Plans.money(p.allTime()),
                Plans.money(p.thisMonth()), p.pendingPayments(), p.failedThisMonth());
        Long verification = get(s, StoreStats::pendingApplications);
        Long slideRequests = get(sl, SlideStats::pending);
        Requests requests = new Requests(verification, slideRequests,
                verification == null || slideRequests == null ? null : verification + slideRequests);
        Slides slideCounts = sl == null ? null : new Slides(sl.live(), sl.pending());
        return new Overview<>(now, sellers, buyers, subscriptions(s, p), revenue, requests, slideCounts,
                series(months, s, p), List.copyOf(degraded));
    }

    private static Subscriptions<BigDecimal> subscriptions(StoreStats s, SubscriptionStats p) {
        if (s == null) {
            return null;
        }
        Map<String, Long> byPlan = new LinkedHashMap<>();
        byPlan.put(Plans.STANDARD, s.billing().standard());
        byPlan.put(Plans.PREMIUM, s.billing().premium());
        Map<String, BigDecimal> prices = null;
        BigDecimal mrr = null;
        if (p != null) {
            prices = new LinkedHashMap<>();
            for (String plan : List.of(Plans.STANDARD, Plans.PREMIUM)) {
                prices.put(plan, Plans.money(p.prices().get(plan)));
            }
            mrr = Plans.mrr(s.billing().standard(), s.billing().premium(), p.prices());
        }
        List<ExpiringStore> expiring = s.expiringSoon().stream().map(store -> new ExpiringStore(store.storeId(),
                store.storeName(), store.slug(), store.plan(), store.expiresAt())).toList();
        return new Subscriptions<>(s.billing().paying() + s.billing().expiring(), s.billing().expiring(),
                s.billing().lapsed(), s.billing().free(), byPlan, mrr, prices, Plans.LABELS, expiring);
    }

    private static List<SeriesPoint<BigDecimal>> series(MarketMonths months, StoreStats s, SubscriptionStats p) {
        Map<String, Long> newStores = new LinkedHashMap<>();
        if (s != null) {
            s.storesPerMonth().forEach(row -> newStores.put(row.month(), row.count()));
        }
        Map<String, MonthRevenue> revenue = new LinkedHashMap<>();
        if (p != null) {
            p.perMonth().forEach(row -> revenue.put(row.month(), row));
        }
        List<SeriesPoint<BigDecimal>> points = new ArrayList<>();
        for (YearMonth month : months.series()) {
            String key = MarketMonths.key(month);
            MonthRevenue paid = revenue.get(key);
            points.add(new SeriesPoint<>(key, MarketMonths.label(month),
                    s == null ? null : newStores.getOrDefault(key, 0L),
                    p == null ? null : paid == null ? 0L : paid.count(),
                    p == null ? null : Plans.money(paid == null ? BigDecimal.ZERO : paid.total())));
        }
        return points;
    }

    private <T> CompletableFuture<Optional<T>> ask(Supplier<T> call) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return Optional.of(call.get());
            } catch (UpstreamUnavailableException unavailable) {
                return Optional.<T>empty();
            }
        }, executor);
    }

    private static void addIfMissing(List<String> degraded, Object part, String name) {
        if (part == null) {
            degraded.add(name);
        }
    }

    private static <T> Long get(T part, Function<T, Long> field) {
        return part == null ? null : field.apply(part);
    }
}
