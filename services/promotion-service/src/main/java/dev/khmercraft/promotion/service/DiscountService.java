package dev.khmercraft.promotion.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.promotion.client.StoreClient;
import dev.khmercraft.promotion.domain.Discount;
import dev.khmercraft.promotion.domain.DiscountScope;
import dev.khmercraft.promotion.domain.DiscountStatus;
import dev.khmercraft.promotion.domain.DiscountType;
import dev.khmercraft.promotion.repo.DiscountRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A seller's store discount codes (§20.9, P10-T11): list, create, delete. Management only; cart and
 * checkout do not redeem them in v1 (Q-08).
 */
@Service
public class DiscountService {

    private static final BigDecimal DEFAULT_VALUE = BigDecimal.TEN;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final Duration DEFAULT_LENGTH = Duration.ofDays(7);
    private static final int MAX_PRODUCTS = 500;

    private final DiscountRepository discounts;
    private final StoreClient stores;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public DiscountService(DiscountRepository discounts, StoreClient stores, IdGenerator ids, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.discounts = discounts;
        this.stores = stores;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record DiscountInput(String name, String code, String type, BigDecimal value, String appliesTo,
            List<String> productIds, String startDate, String endDate) {
    }

    public List<Discount> list(CurrentUser caller, UUID storeId) {
        requireOwnedStore(caller, storeId);
        return discounts.findByStoreIdOrderByCreatedAtDesc(storeId);
    }

    /** Defaults: PERCENTAGE, value 10, ALL_PRODUCTS, start now, end start + 7 days (PROMO-9). */
    public Discount create(CurrentUser caller, UUID storeId, DiscountInput input) {
        Problems problems = new Problems();
        String name = problems.required("name", input.name(), 1, 120);
        String code = problems.text("code", input.code(), 40);
        if (code != null) {
            code = code.toUpperCase(Locale.ROOT);
        }
        DiscountType type = DiscountType.PERCENTAGE;
        if (input.type() != null) {
            type = Problems.parseEnum(DiscountType.class, input.type());
            if (type == null) {
                problems.add("type", "must be PERCENTAGE or FIXED");
            }
        }
        BigDecimal value = input.value() == null ? DEFAULT_VALUE : input.value();
        if (value.signum() < 0 || value.stripTrailingZeros().scale() > 2) {
            problems.add("value", "must be a non-negative number with at most 2 decimals");
        } else if (type == DiscountType.PERCENTAGE && value.compareTo(HUNDRED) > 0) {
            // TODO(decision): legacy accepted any percentage. Default applied: at most 100. See open-questions.md Q-96.
            problems.add("value", "must be at most 100 for a percentage");
        }
        DiscountScope appliesTo = DiscountScope.ALL_PRODUCTS;
        if (input.appliesTo() != null) {
            appliesTo = Problems.parseEnum(DiscountScope.class, input.appliesTo());
            if (appliesTo == null) {
                problems.add("appliesTo", "must be ALL_PRODUCTS or SPECIFIC_PRODUCTS");
            }
        }
        List<UUID> productIds = new ArrayList<>();
        if (input.productIds() != null) {
            if (input.productIds().size() > MAX_PRODUCTS) {
                problems.add("productIds", "must list at most " + MAX_PRODUCTS + " products");
            }
            for (String id : input.productIds()) {
                UUID parsed = SlideService.uuid(problems, "productIds", id, true);
                if (parsed != null && !productIds.contains(parsed)) {
                    productIds.add(parsed);
                }
            }
        }
        Instant start = PromotionTime.parse(problems, "startDate", input.startDate());
        Instant end = PromotionTime.parse(problems, "endDate", input.endDate());
        problems.throwIfAny();

        requireOwnedStore(caller, storeId);
        Instant now = clock.instant();
        Instant startDate = start != null ? start : now;
        Instant endDate = end != null ? end : startDate.plus(DEFAULT_LENGTH);
        if (!endDate.isAfter(startDate)) {
            throw Problems.single("endDate", "must be after the start date");
        }
        String finalCode = code;
        DiscountType finalType = type;
        DiscountScope finalScope = appliesTo;
        try {
            return transaction.execute(tx -> {
                if (finalCode != null && discounts.codeTaken(storeId, finalCode)) {
                    throw codeTaken();
                }
                return discounts.saveAndFlush(new Discount(ids.nextId(), null, storeId, caller.id(), name, finalCode,
                        finalType, value, finalScope, productIds, startDate, endDate,
                        startDate.isAfter(now) ? DiscountStatus.SCHEDULED : DiscountStatus.ACTIVE, 0, now, now));
            });
        } catch (DataIntegrityViolationException raced) {
            throw codeTaken();
        }
    }

    /** Another store's discount, or a foreign store, is {@code 404} (PROMO-11, A-7). */
    public void delete(CurrentUser caller, UUID storeId, UUID discountId) {
        requireOwnedStore(caller, storeId);
        transaction.executeWithoutResult(tx -> discounts.delete(discounts.findByIdAndStoreId(discountId, storeId)
                .orElseThrow(() -> new PlatformException(ErrorCode.NOT_FOUND, "Promotion not found"))));
    }

    public Instant now() {
        return clock.instant();
    }

    private void requireOwnedStore(CurrentUser caller, UUID storeId) {
        stores.find(storeId)
                .filter(store -> caller.id().equals(store.ownerId()))
                .orElseThrow(() -> new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found"));
    }

    private static PlatformException codeTaken() {
        return new PlatformException(ErrorCode.DISCOUNT_CODE_TAKEN, "This store already has a discount with that code");
    }
}
