package dev.khmercraft.admin.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The legacy plan rules the admin screens show (legacy {@code subscriptions.service.ts}). */
public final class Plans {

    public static final String STARTER = "STARTER";
    public static final String STANDARD = "STANDARD";
    public static final String PREMIUM = "PREMIUM";

    /** Legacy {@code PLAN_LABELS}. */
    public static final Map<String, String> LABELS = labels();

    private Plans() {
    }

    /** Legacy {@code effectivePlan}: a paid plan counts only until it expires. */
    public static String effective(String plan, Instant expiresAt, Instant now) {
        if (plan == null || STARTER.equals(plan) || expiresAt == null || !expiresAt.isAfter(now)) {
            return STARTER;
        }
        return plan;
    }

    public static String label(String effectivePlan) {
        return LABELS.getOrDefault(effectivePlan, "Starter");
    }

    /** Monthly recurring revenue: what the stores on a paid plan pay per period (BR-01 rounding). */
    public static BigDecimal mrr(long standard, long premium, Map<String, BigDecimal> prices) {
        BigDecimal total = price(prices, STANDARD).multiply(BigDecimal.valueOf(standard))
                .add(price(prices, PREMIUM).multiply(BigDecimal.valueOf(premium)));
        return money(total);
    }

    /** Starter costs nothing; a paid plan costs its current price. */
    public static BigDecimal monthlyPrice(String effectivePlan, Map<String, BigDecimal> prices) {
        return STARTER.equals(effectivePlan) ? money(BigDecimal.ZERO) : money(price(prices, effectivePlan));
    }

    public static BigDecimal money(BigDecimal amount) {
        return (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal price(Map<String, BigDecimal> prices, String plan) {
        BigDecimal price = prices.get(plan);
        return price == null ? BigDecimal.ZERO : price;
    }

    private static Map<String, String> labels() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put(STANDARD, "Growth");
        labels.put(PREMIUM, "Professional");
        return Collections.unmodifiableMap(labels);
    }
}
