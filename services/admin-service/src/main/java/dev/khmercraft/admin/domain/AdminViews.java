package dev.khmercraft.admin.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * The admin overview and sellers list in the legacy shape ({@code admin.service.ts}). Money is a type parameter: a
 * plain number on the legacy paths, {@code MoneyResponse} on {@code /api/v1} (C-9). A section whose service did not
 * answer is null and named in {@code degraded} (Q-123).
 */
public final class AdminViews {

    private AdminViews() {
    }

    public record Overview<M>(Instant generatedAt, Sellers sellers, Buyers buyers, Subscriptions<M> subscriptions,
            Revenue<M> revenue, Requests requests, Slides slides, List<SeriesPoint<M>> series, List<String> degraded) {

        public <N> Overview<N> map(Function<M, N> money) {
            return new Overview<>(generatedAt, sellers, buyers, subscriptions == null ? null : subscriptions.map(money),
                    revenue == null ? null : revenue.map(money), requests, slides,
                    series.stream().map(point -> point.map(money)).toList(), degraded);
        }
    }

    /** Owner accounts (auth-service) and their stores (store-service). */
    public record Sellers(Long accounts, Long newThisMonth, Long suspended, Long stores, Long newStoresThisMonth,
            Long onboarded, Long verified) {
    }

    public record Buyers(Long accounts, Long newThisMonth) {
    }

    /** {@code paying} counts the expiring ones too, as legacy did. */
    public record Subscriptions<M>(long paying, long expiring, long lapsed, long free, Map<String, Long> byPlan, M mrr,
            Map<String, M> prices, Map<String, String> labels, List<ExpiringStore> expiringSoon) {

        <N> Subscriptions<N> map(Function<M, N> money) {
            return new Subscriptions<>(paying, expiring, lapsed, free, byPlan, apply(mrr, money), mapValues(prices, money),
                    labels, expiringSoon);
        }
    }

    public record ExpiringStore(UUID storeId, String storeName, String slug, String plan, Instant expiresAt) {
    }

    public record Revenue<M>(M allTime, M thisMonth, long pendingPayments, long failedThisMonth) {

        <N> Revenue<N> map(Function<M, N> money) {
            return new Revenue<>(apply(allTime, money), apply(thisMonth, money), pendingPayments, failedThisMonth);
        }
    }

    /** Applications waiting for review (store-service) and slides waiting for review (promotion-service). */
    public record Requests(Long verification, Long slides, Long total) {
    }

    public record Slides(long live, long pending) {
    }

    /** A month of the series: new stores (store-service), and plan payments and their revenue (payment-service). */
    public record SeriesPoint<M>(String month, String label, Long newStores, Long planPayments, M revenue) {

        <N> SeriesPoint<N> map(Function<M, N> money) {
            return new SeriesPoint<>(month, label, newStores, planPayments, apply(revenue, money));
        }
    }

    public record SellerPage<M>(List<SellerRow<M>> sellers, Pagination pagination, List<String> degraded) {

        public <N> SellerPage<N> map(Function<M, N> money) {
            return new SellerPage<>(sellers.stream().map(row -> row.map(money)).toList(), pagination, degraded);
        }
    }

    /** {@code productCount} or {@code owner} is null when catalog or auth did not answer; {@code owner} also when the
     * account is gone. */
    public record SellerRow<M>(UUID storeId, String storeName, String slug, String category, String location,
            Instant createdAt, String onboardingStatus, String verificationStatus, Long productCount, Owner owner,
            SellerBilling<M> billing) {

        <N> SellerRow<N> map(Function<M, N> money) {
            return new SellerRow<>(storeId, storeName, slug, category, location, createdAt, onboardingStatus,
                    verificationStatus, productCount, owner, billing.map(money));
        }
    }

    public record Owner(UUID id, String name, String email, String status, String role, Instant joinedAt) {
    }

    /** The payment fields are null when payment-service did not answer. */
    public record SellerBilling<M>(String status, String plan, String effectivePlan, String planLabel, M monthlyPrice,
            Instant expiresAt, M totalPaid, Long paidCount, Instant lastPaidAt, String lastAttemptStatus,
            Instant lastAttemptAt) {

        <N> SellerBilling<N> map(Function<M, N> money) {
            return new SellerBilling<>(status, plan, effectivePlan, planLabel, apply(monthlyPrice, money), expiresAt,
                    apply(totalPaid, money), paidCount, lastPaidAt, lastAttemptStatus, lastAttemptAt);
        }
    }

    public record Pagination(int page, int limit, long total, long totalPages) {
    }

    /**
     * The platform settings (Q-125): payout's settings view plus the plan prices. {@code commissionRate} is a
     * percentage, not money.
     */
    public record Settings<M>(BigDecimal commissionRate, String payoutSchedule, int payoutWeekday, int holdDays,
            M minimumPayout, Instant nextPayoutDate, Instant updatedAt,
            Map<String, M> planPrices) {

        public <N> Settings<N> map(Function<M, N> money) {
            return new Settings<>(commissionRate, payoutSchedule, payoutWeekday, holdDays, apply(minimumPayout, money),
                    nextPayoutDate, updatedAt, mapValues(planPrices, money));
        }
    }

    private static <M, N> N apply(M amount, Function<M, N> money) {
        return amount == null ? null : money.apply(amount);
    }

    private static <M, N> Map<String, N> mapValues(Map<String, M> amounts, Function<M, N> money) {
        if (amounts == null) {
            return null;
        }
        Map<String, N> mapped = new LinkedHashMap<>();
        amounts.forEach((plan, amount) -> mapped.put(plan, apply(amount, money)));
        return mapped;
    }
}
