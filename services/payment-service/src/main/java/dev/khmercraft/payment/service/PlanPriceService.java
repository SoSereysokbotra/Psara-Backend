package dev.khmercraft.payment.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.payment.domain.PlanPrice;
import dev.khmercraft.payment.domain.SubscriptionPlan;
import dev.khmercraft.payment.repo.PlanPriceRepository;
import dev.khmercraft.security.web.RequestOrigins;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Plan prices for admin settings (feature 69, Q-125): a read and an audited update of {@code plan_prices}. New
 * prices apply to subscription checkouts started afterwards; payments already made keep their amount.
 */
@Service
public class PlanPriceService {

    static final BigDecimal MAX_PRICE = BigDecimal.valueOf(10_000);
    private static final List<SubscriptionPlan> PRICED = List.of(SubscriptionPlan.STANDARD, SubscriptionPlan.PREMIUM);
    private static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private final PlanPriceRepository prices;
    private final Outbox outbox;

    public PlanPriceService(PlanPriceRepository prices, Outbox outbox) {
        this.prices = prices;
        this.outbox = outbox;
    }

    /** Plan name to monthly amount, STANDARD then PREMIUM. */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> view() {
        return snapshot(PRICED.stream().map(this::row).toList());
    }

    /**
     * Sets the given plans' amounts (more than 0, at most 10000, rounded HALF_UP to cents); an unknown plan is
     * {@code 422}. When an amount changes, {@code admin.action.performed.v1} {@code PLAN_PRICES_UPDATED} is appended
     * in the same transaction with the prices before and after (Q-124).
     */
    @Transactional
    public Map<String, BigDecimal> update(UUID actorUserId, Map<String, BigDecimal> requested) {
        Map<SubscriptionPlan, BigDecimal> changes = validate(requested == null ? Map.of() : requested);
        List<PlanPrice> rows = PRICED.stream().map(this::row).toList();
        Map<String, BigDecimal> before = snapshot(rows);
        boolean changed = false;
        for (PlanPrice row : rows) {
            BigDecimal amount = changes.get(row.getPlan());
            if (amount != null && amount.compareTo(row.getAmount()) != 0) {
                row.setAmount(amount);
                changed = true;
            }
        }
        Map<String, BigDecimal> after = snapshot(rows);
        if (changed) {
            prices.saveAll(rows);
            outbox.append(OutboxMessage.of("admin-action", actorUserId, ADMIN_ACTION_PERFORMED, AdminAction.of(
                    actorUserId, "PLAN_PRICES_UPDATED", "plan-prices", null, plain(before), plain(after), null,
                    RequestOrigins.current())));
        }
        return after;
    }

    private PlanPrice row(SubscriptionPlan plan) {
        return prices.findById(plan)
                .orElseThrow(() -> new IllegalStateException("plan_prices seed row is missing for " + plan));
    }

    private static Map<SubscriptionPlan, BigDecimal> validate(Map<String, BigDecimal> requested) {
        Map<String, String> errors = new LinkedHashMap<>();
        Map<SubscriptionPlan, BigDecimal> changes = new LinkedHashMap<>();
        requested.forEach((key, amount) -> {
            SubscriptionPlan plan = PRICED.stream().filter(p -> p.name().equals(key)).findFirst().orElse(null);
            if (plan == null) {
                errors.put("planPrices." + key, "must be STANDARD or PREMIUM");
            } else if (amount == null || amount.signum() <= 0 || amount.compareTo(MAX_PRICE) > 0) {
                errors.put("planPrices." + key, "must be more than 0 and at most 10000");
            } else {
                changes.put(plan, amount.setScale(2, RoundingMode.HALF_UP));
            }
        });
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid plan prices", errors);
        }
        return changes;
    }

    private static Map<String, BigDecimal> snapshot(List<PlanPrice> rows) {
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        rows.forEach(row -> values.put(row.getPlan().name(), row.getAmount().setScale(2, RoundingMode.HALF_UP)));
        return values;
    }

    private static Map<String, String> plain(Map<String, BigDecimal> values) {
        Map<String, String> text = new LinkedHashMap<>();
        values.forEach((plan, amount) -> text.put(plan, amount.toPlainString()));
        return text;
    }
}
