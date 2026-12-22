package dev.khmercraft.admin.service;

import dev.khmercraft.admin.client.UpstreamUnavailableException;
import dev.khmercraft.admin.client.Upstreams;
import dev.khmercraft.admin.client.Upstreams.ProductCount;
import dev.khmercraft.admin.client.Upstreams.Store;
import dev.khmercraft.admin.client.Upstreams.StorePage;
import dev.khmercraft.admin.client.Upstreams.StorePayments;
import dev.khmercraft.admin.client.Upstreams.StoreSearch;
import dev.khmercraft.admin.client.Upstreams.StoresPayments;
import dev.khmercraft.admin.client.Upstreams.User;
import dev.khmercraft.admin.domain.AdminViews.Owner;
import dev.khmercraft.admin.domain.AdminViews.Pagination;
import dev.khmercraft.admin.domain.AdminViews.SellerBilling;
import dev.khmercraft.admin.domain.AdminViews.SellerPage;
import dev.khmercraft.admin.domain.AdminViews.SellerRow;
import dev.khmercraft.admin.domain.Plans;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * {@code GET /api/admin/sellers} (§20.13, legacy {@code listSellers}): one row per store, newest first, with its owner
 * (auth), billing (store) and payment history (payment) and its product count (catalog). The page itself comes from
 * store-service, which must answer; the other three only enrich it and are named in {@code degraded} when they do
 * not (Q-123).
 */
@Service
public class AdminSellersService {

    /** The legacy query parameters, as {@code admin.controller.ts} read them. */
    public record SellerQuery(String billing, String q, String storeIds, String page, String limit) {
    }

    private static final Set<String> BILLING = Set.of("all", "paying", "expiring", "lapsed", "free");
    private static final int MAX_LIMIT = 100;
    private static final int MAX_STORE_IDS = 100;
    private static final int MAX_SEARCH = 80;

    private final Upstreams upstreams;
    private final Clock clock;

    public AdminSellersService(Upstreams upstreams, Clock clock) {
        this.upstreams = upstreams;
        this.clock = clock;
    }

    // TODO(decision): Q-123 the sellers query. Default applied: the legacy billing/q/storeIds/page/limit parameters;
    // the spec's status and plan filters are not read. See open-questions.md.
    public SellerPage<BigDecimal> list(SellerQuery query) {
        Instant now = clock.instant();
        int page = Math.max(1, number(query.page(), 1));
        int limit = Math.min(MAX_LIMIT, Math.max(1, number(query.limit(), 20)));
        String billing = query.billing() != null && BILLING.contains(query.billing()) ? query.billing() : "all";
        List<String> degraded = new ArrayList<>();

        String needle = query.q() == null ? "" : query.q().trim();
        if (needle.length() > MAX_SEARCH) {
            needle = needle.substring(0, MAX_SEARCH);
        }
        List<UUID> owners = List.of();
        if (!needle.isEmpty()) {
            try {
                owners = upstreams.userIdsMatching(needle);
            } catch (UpstreamUnavailableException unavailable) {
                degraded.add("owners");
            }
        }

        StorePage stores;
        try {
            stores = upstreams.stores(new StoreSearch(needle.isEmpty() ? null : needle, owners,
                    storeIds(query.storeIds()), billing, page, limit));
        } catch (UpstreamUnavailableException unavailable) {
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Service is temporarily unavailable");
        }

        List<UUID> ids = stores.stores().stream().map(Store::id).toList();
        Map<UUID, User> ownerById = null;
        StoresPayments payments = null;
        Map<UUID, Long> productsByStore = null;
        if (!ids.isEmpty()) {
            List<UUID> ownerIds = stores.stores().stream().map(Store::ownerId).distinct().toList();
            try {
                ownerById = byId(upstreams.users(ownerIds), User::id);
            } catch (UpstreamUnavailableException unavailable) {
                degraded.add("owners");
            }
            try {
                payments = upstreams.storePayments(ids);
            } catch (UpstreamUnavailableException unavailable) {
                degraded.add("payments");
            }
            try {
                productsByStore = upstreams.productCounts(ids).stream()
                        .collect(Collectors.toMap(ProductCount::storeId, ProductCount::count));
            } catch (UpstreamUnavailableException unavailable) {
                degraded.add("products");
            }
        }

        Map<UUID, StorePayments> paymentsByStore = payments == null ? null : byId(payments.stores(),
                StorePayments::storeId);
        List<SellerRow<BigDecimal>> rows = new ArrayList<>();
        for (Store store : stores.stores()) {
            Long products = productsByStore == null ? null : productsByStore.getOrDefault(store.id(), 0L);
            Owner owner = ownerById == null ? null : owner(ownerById.get(store.ownerId()));
            rows.add(new SellerRow<>(store.id(), store.name(), store.slug(), store.category(), store.location(),
                    store.createdAt(), store.onboardingStatus(), store.verificationStatus(), products, owner,
                    billing(store, payments, paymentsByStore, now)));
        }
        long totalPages = Math.max(1, (stores.total() + limit - 1) / limit);
        return new SellerPage<>(rows, new Pagination(page, limit, stores.total(), totalPages),
                degraded.stream().distinct().toList());
    }

    private static SellerBilling<BigDecimal> billing(Store store, StoresPayments payments,
            Map<UUID, StorePayments> paymentsByStore, Instant now) {
        String effective = Plans.effective(store.plan(), store.planExpiresAt(), now);
        if (payments == null) {
            return new SellerBilling<>(store.billingStatus(), store.plan(), effective, Plans.label(effective), null,
                    store.planExpiresAt(), null, null, null, null, null);
        }
        StorePayments stats = paymentsByStore.get(store.id());
        return new SellerBilling<>(store.billingStatus(), store.plan(), effective, Plans.label(effective),
                Plans.monthlyPrice(effective, payments.prices()), store.planExpiresAt(),
                Plans.money(stats == null ? BigDecimal.ZERO : stats.totalPaid()), stats == null ? 0L : stats.paidCount(),
                stats == null ? null : stats.lastPaidAt(), stats == null ? null : stats.lastAttemptStatus(),
                stats == null ? null : stats.lastAttemptAt());
    }

    private static Owner owner(User user) {
        return user == null ? null
                : new Owner(user.id(), user.name(), user.email(), user.status(), user.role(), user.createdAt());
    }

    /** Legacy {@code storeIds}: comma separated, the first 100, malformed ids dropped; given but empty finds none. */
    private static List<UUID> storeIds(String raw) {
        if (raw == null) {
            return null;
        }
        List<UUID> ids = new ArrayList<>();
        String[] parts = raw.split(",", -1);
        for (int i = 0; i < Math.min(MAX_STORE_IDS, parts.length); i++) {
            try {
                ids.add(UUID.fromString(parts[i].trim()));
            } catch (IllegalArgumentException malformed) {
                // Legacy drops an id it cannot read.
            }
        }
        return ids;
    }

    /** Legacy {@code Number(value) || fallback}: anything unreadable or zero is the fallback; decimals are cut. */
    private static int number(String raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            double value = Double.parseDouble(raw.trim());
            if (Double.isNaN(value) || value == 0) {
                return fallback;
            }
            return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, Math.floor(value)));
        } catch (NumberFormatException unreadable) {
            return fallback;
        }
    }

    private static <T> Map<UUID, T> byId(List<T> items, Function<T, UUID> id) {
        Map<UUID, T> map = new HashMap<>();
        items.forEach(item -> map.put(id.apply(item), item));
        return map;
    }
}
