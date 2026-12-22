package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.StoreCollection;
import dev.khmercraft.store.repo.StoreCollectionRepository;
import java.text.Normalizer;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Store-scoped collection mutations (§20.8, P7-T13). */
@Service
public class StoreCollectionWriteService {

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

    private final StoreLookup lookup;
    private final StoreCollectionRepository collections;
    private final CatalogClient catalog;
    private final IdGenerator ids;
    private final Clock clock;

    public StoreCollectionWriteService(
            StoreLookup lookup,
            StoreCollectionRepository collections,
            CatalogClient catalog,
            IdGenerator ids,
            Clock clock) {
        this.lookup = lookup;
        this.collections = collections;
        this.catalog = catalog;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<StoreCollection> listOwned(String storeId, UUID callerId) {
        Store store = lookup.owned(storeId, callerId);
        return collections.findByStoreIdOrderBySortOrderAscCreatedAtDescIdAsc(store.getId());
    }

    @Transactional
    public StoreCollection create(
            String storeId,
            UUID callerId,
            String rawName,
            String description,
            String coverImage,
            List<UUID> productIds,
            Boolean visible) {
        Store store = lookup.owned(storeId, callerId);
        String name = validateName(rawName);
        String cover = validateCover(coverImage);
        List<UUID> validatedProducts = validateProductsBelongToStore(store.getId(), productIds);
        String slug = uniqueSlug(store.getId(), slugify(name));
        int order = collections.findByStoreIdOrderBySortOrderAscCreatedAtDescIdAsc(store.getId()).size();
        StoreCollection created = new StoreCollection(
                ids.nextId(),
                store.getId(),
                name,
                slug,
                trimToNull(description),
                cover,
                validatedProducts,
                visible == null || visible,
                order,
                clock.instant());
        return collections.save(created);
    }

    @Transactional
    public StoreCollection update(
            String storeId,
            UUID collectionId,
            UUID callerId,
            String rawName,
            String description,
            String coverImage,
            List<UUID> productIds,
            Boolean visible,
            Integer sortOrder) {
        Store store = lookup.owned(storeId, callerId);
        StoreCollection existing = collections.findByIdAndStoreId(collectionId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.COLLECTION_NOT_FOUND, "Collection not found"));
        String name = rawName == null ? existing.getName() : validateName(rawName);
        String cover = coverImage == null ? existing.getCoverImage() : validateCover(coverImage);
        List<UUID> validatedProducts = productIds == null ? null : validateProductsBelongToStore(store.getId(), productIds);
        existing.update(
                name,
                description == null ? existing.getDescription() : trimToNull(description),
                cover,
                validatedProducts,
                visible == null ? existing.isVisible() : visible,
                sortOrder == null ? existing.getSortOrder() : sortOrder);
        return collections.save(existing);
    }

    @Transactional
    public void delete(String storeId, UUID collectionId, UUID callerId) {
        Store store = lookup.owned(storeId, callerId);
        StoreCollection existing = collections.findByIdAndStoreId(collectionId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.COLLECTION_NOT_FOUND, "Collection not found"));
        collections.delete(existing);
    }

    private List<UUID> validateProductsBelongToStore(UUID storeId, List<UUID> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return List.of();
        }
        List<CatalogClient.CatalogProduct> found = catalog.products(productIds);
        Set<UUID> validIds = found.stream()
                .filter(p -> storeId.equals(p.sellerId()))
                .map(CatalogClient.CatalogProduct::id)
                .collect(Collectors.toSet());
        if (!validIds.containsAll(productIds)) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Products must belong to this store",
                    Map.of("productIds", "contains unknown or foreign product id"));
        }
        return List.copyOf(productIds);
    }

    private String uniqueSlug(UUID storeId, String base) {
        String candidate = base;
        int suffix = 2;
        while (collections.existsByStoreIdAndSlug(storeId, candidate)) {
            candidate = base + "-" + suffix;
            suffix++;
        }
        return candidate;
    }

    private static String validateName(String rawName) {
        String name = trimToNull(rawName);
        if (name == null || name.length() > 100) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid collection name",
                    Map.of("name", "must be 1-100 characters"));
        }
        return name;
    }

    private static String validateCover(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        String url = MediaUrl.publicOrNull(rawUrl.trim());
        if (url == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid cover image URL",
                    Map.of("coverImage", "must be an http/https URL"));
        }
        return url;
    }

    private static String slugify(String raw) {
        String ascii = Normalizer.normalize(raw.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        String slug = NON_ALNUM.matcher(ascii).replaceAll("-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "collection" : slug;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
