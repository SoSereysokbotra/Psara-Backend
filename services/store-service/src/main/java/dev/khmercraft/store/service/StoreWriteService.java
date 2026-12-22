package dev.khmercraft.store.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.RequestOrigin;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.StoreAppearance;
import dev.khmercraft.store.domain.StoreTheme;
import dev.khmercraft.store.domain.SubscriptionPlan;
import dev.khmercraft.store.repo.StoreRepository;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Store creation and profile updates (§20.7, P7-T11). */
@Service
public class StoreWriteService {

    private static final int MAX_FEATURED = 12;
    private static final int MAX_COVERS = 10;
    private static final Set<String> PAYMENT_METHODS = Set.of("ABA", "STRIPE", "FREE");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

    private final StoreRepository stores;
    private final StoreLookup lookup;
    private final AuthClient auth;
    private final Outbox outbox;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public StoreWriteService(
            StoreRepository stores,
            StoreLookup lookup,
            AuthClient auth,
            Outbox outbox,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.stores = stores;
        this.lookup = lookup;
        this.auth = auth;
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateStoreCommand(
            String storeName,
            String storeDescription,
            StoreAppearance appearance,
            String location,
            String phoneNumber,
            String category,
            String logoUrl,
            String bannerUrl,
            String subscriptionPlan,
            String paymentMethod) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateProfileCommand(
            String storeName,
            String storeDescription,
            StoreAppearance appearance,
            String storeTagline,
            String announcement,
            String theme,
            Boolean showContact,
            List<UUID> featuredProductIds,
            String location,
            String phoneNumber,
            String category,
            String logoUrl,
            String bannerUrl,
            String storeAvatarUrl,
            List<String> storeCoverImages) {

        boolean isEmpty() {
            return storeName == null && storeDescription == null && appearance == null
                    && storeTagline == null && announcement == null && theme == null
                    && showContact == null && featuredProductIds == null && location == null
                    && phoneNumber == null && category == null && logoUrl == null
                    && bannerUrl == null && storeAvatarUrl == null && storeCoverImages == null;
        }
    }

    public record CreateStoreResult(
            Store store,
            boolean roleChanged,
            String pendingPlan,
            List<String> setCookies) {
    }

    /**
     * Opens the caller's store. auth-service is asked first and outside any transaction (A-6, BUG-043): it refuses
     * an inactive or unverified account and, when the onboarding names a plan or a payment method, makes a BUYER a
     * SELLER with a new session. The store and {@code store.created.v1} are then written in one transaction. If
     * that write fails after the promotion, the account stays a SELLER without a store; asking again creates it.
     */
    public CreateStoreResult createStore(UUID userId, CreateStoreCommand cmd, RequestOrigin origin) {
        Map<String, String> errors = new LinkedHashMap<>();
        String name = trimToNull(cmd.storeName());
        if (name == null || name.length() < 2 || name.length() > 160) {
            errors.put("storeName", "must be 2-160 characters");
        }
        String pendingPlan = parsePendingPlan(cmd.subscriptionPlan(), errors);
        String paymentMethod = parsePaymentMethod(cmd.paymentMethod(), errors);
        String logo = validateOptionalUrl(cmd.logoUrl(), "logoUrl", errors);
        String banner = validateOptionalUrl(cmd.bannerUrl(), "bannerUrl", errors);
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid store payload", errors);
        }

        if (!stores.findByUserId(userId).isEmpty()) {
            throw new PlatformException(ErrorCode.SLUG_TAKEN, "User already owns a store");
        }

        boolean onboardingIncludesPlanOrPayment = pendingPlan != null || paymentMethod != null;
        AuthClient.OnboardingResult onboarding = auth.completeSellerOnboarding(userId, onboardingIncludesPlanOrPayment,
                origin);
        Store saved = transactions.execute(tx -> saveNewStore(userId, cmd, name, logo, banner, paymentMethod));
        return new CreateStoreResult(
                saved,
                onboarding.roleChanged(),
                pendingPlan,
                onboarding.setCookies() == null ? List.of() : onboarding.setCookies());
    }

    private Store saveNewStore(UUID userId, CreateStoreCommand cmd, String name, String logo, String banner,
            String paymentMethod) {
        if (!stores.findByUserId(userId).isEmpty()) {
            // A concurrent request opened it while auth-service was being asked.
            throw new PlatformException(ErrorCode.SLUG_TAKEN, "User already owns a store");
        }
        Instant now = clock.instant();
        String slug = uniqueSlug(slugify(name));
        Store store = new Store(
                ids.nextId(),
                userId,
                name,
                slug,
                trimToNull(cmd.category()),
                trimToNull(cmd.storeDescription()),
                now);
        store.configureInitialDetails(
                cmd.appearance(),
                trimToNull(cmd.location()),
                trimToNull(cmd.phoneNumber()),
                logo,
                banner == null ? List.of() : List.of(banner),
                paymentMethod);

        Store saved = stores.save(store);
        outbox.append(new OutboxMessage(
                "store", saved.getId(), "store.created.v1",
                StoreEvents.StoreCreatedData.from(saved),
                "store-create-" + saved.getId()));
        return saved;
    }

    @Transactional
    public Store updateProfile(String storeId, UUID callerId, UpdateProfileCommand cmd) {
        if (cmd == null || cmd.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Profile update requires at least one field",
                    Map.of("body", "must not be empty"));
        }
        Store store = lookup.owned(storeId, callerId);

        Map<String, String> errors = new LinkedHashMap<>();
        String name = cmd.storeName() == null ? store.getStoreName() : trimToNull(cmd.storeName());
        if (name == null || name.length() < 2 || name.length() > 160) {
            errors.put("storeName", "must be 2-160 characters");
        }
        StoreTheme theme = store.getTheme();
        if (cmd.theme() != null) {
            try {
                theme = StoreTheme.valueOf(cmd.theme().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException invalid) {
                errors.put("theme", "must be FOREST, CLAY, GOLD or MIDNIGHT");
            }
        }
        if (cmd.featuredProductIds() != null && cmd.featuredProductIds().size() > MAX_FEATURED) {
            errors.put("featuredProductIds", "must have at most 12 items");
        }
        String avatar = store.getAvatarUrl();
        String requestedAvatar = cmd.storeAvatarUrl() != null ? cmd.storeAvatarUrl() : cmd.logoUrl();
        if (requestedAvatar != null) {
            avatar = validateOptionalUrl(requestedAvatar, "logoUrl", errors);
        }
        List<String> covers = store.getCoverUrls();
        if (cmd.storeCoverImages() != null) {
            if (cmd.storeCoverImages().size() > MAX_COVERS) {
                errors.put("storeCoverImages", "must have at most 10 items");
            } else {
                covers = cmd.storeCoverImages().stream()
                        .map(url -> validateOptionalUrl(url, "storeCoverImages", errors))
                        .filter(url -> url != null)
                        .toList();
            }
        } else if (cmd.bannerUrl() != null) {
            String banner = validateOptionalUrl(cmd.bannerUrl(), "bannerUrl", errors);
            covers = banner == null ? List.of() : List.of(banner);
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid store profile payload", errors);
        }

        store.updateProfile(
                name,
                cmd.storeDescription() == null ? store.getDescription() : trimToNull(cmd.storeDescription()),
                cmd.appearance() == null ? store.getAppearance() : cmd.appearance(),
                cmd.storeTagline() == null ? store.getTagline() : trimToNull(cmd.storeTagline()),
                cmd.announcement() == null ? store.getAnnouncement() : trimToNull(cmd.announcement()),
                theme,
                cmd.showContact() == null ? store.isShowContact() : cmd.showContact(),
                cmd.featuredProductIds() == null ? store.getFeaturedProductIds() : cmd.featuredProductIds(),
                cmd.location() == null ? store.getLocation() : trimToNull(cmd.location()),
                cmd.phoneNumber() == null ? store.getPhoneNumber() : trimToNull(cmd.phoneNumber()),
                cmd.category() == null ? store.getCategory() : trimToNull(cmd.category()),
                avatar,
                covers,
                clock.instant());

        Store saved = stores.save(store);
        outbox.append(new OutboxMessage(
                "store", saved.getId(), "store.updated.v1",
                StoreEvents.StoreEventData.from(saved),
                "store-update-" + saved.getId() + "-" + ids.nextId()));
        return saved;
    }

    private String uniqueSlug(String base) {
        String candidate = base;
        int suffix = 2;
        while (stores.existsBySlug(candidate)) {
            candidate = base + "-" + suffix;
            suffix++;
        }
        return candidate;
    }

    private static String parsePendingPlan(String raw, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return SubscriptionPlan.valueOf(raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException invalid) {
            errors.put("subscriptionPlan", "must be STARTER, STANDARD or PREMIUM");
            return null;
        }
    }

    private static String parsePaymentMethod(String raw, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!PAYMENT_METHODS.contains(normalized)) {
            errors.put("paymentMethod", "must be ABA, STRIPE or FREE");
            return null;
        }
        return normalized;
    }

    private static String validateOptionalUrl(String raw, String field, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String url = MediaUrl.publicOrNull(raw.trim());
        if (url == null) {
            errors.put(field, "must be an http/https URL");
        }
        return url;
    }

    private static String slugify(String raw) {
        String ascii = Normalizer.normalize(raw.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        String slug = NON_ALNUM.matcher(ascii).replaceAll("-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "store" : slug;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
