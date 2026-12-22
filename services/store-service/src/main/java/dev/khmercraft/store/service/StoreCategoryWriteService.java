package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.StoreCategory;
import dev.khmercraft.store.domain.StoreSubcategory;
import dev.khmercraft.store.repo.StoreCategoryRepository;
import dev.khmercraft.store.repo.StoreSubcategoryRepository;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Store-scoped category and subcategory mutations (§20.8, P7-T13). */
@Service
public class StoreCategoryWriteService {

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

    private final StoreLookup lookup;
    private final StoreCategoryRepository categories;
    private final StoreSubcategoryRepository subcategories;
    private final IdGenerator ids;

    public StoreCategoryWriteService(
            StoreLookup lookup,
            StoreCategoryRepository categories,
            StoreSubcategoryRepository subcategories,
            IdGenerator ids) {
        this.lookup = lookup;
        this.categories = categories;
        this.subcategories = subcategories;
        this.ids = ids;
    }

    @Transactional
    public StoreCategory createCategory(
            String storeId, UUID callerId, String rawName, String description, String imageUrl) {
        Store store = lookup.owned(storeId, callerId);
        String name = validateName(rawName);
        String cleanImage = validateImage(imageUrl);
        String slug = uniqueCategorySlug(store.getId(), slugify(name));
        int nextOrder = categories.findByStoreIdOrderBySortOrderAscIdAsc(store.getId()).size();
        StoreCategory cat = new StoreCategory(
                ids.nextId(), store.getId(), name, slug, trimToNull(description), cleanImage, nextOrder);
        return categories.save(cat);
    }

    @Transactional
    public List<StoreCategory> reorderCategories(String storeId, UUID callerId, List<UUID> orderedIds) {
        Store store = lookup.owned(storeId, callerId);
        if (orderedIds == null || orderedIds.isEmpty() || orderedIds.size() > 200) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid orderedIds",
                    Map.of("orderedIds", "must contain 1-200 ids"));
        }
        Map<UUID, StoreCategory> byId = categories.findByStoreIdOrderBySortOrderAscIdAsc(store.getId()).stream()
                .collect(Collectors.toMap(StoreCategory::getId, Function.identity()));
        for (int i = 0; i < orderedIds.size(); i++) {
            UUID id = orderedIds.get(i);
            StoreCategory category = byId.get(id);
            if (category == null) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Unknown category id in reorder list",
                        Map.of("orderedIds", "unknown category id " + id));
            }
            category.setSortOrder(i);
        }
        categories.saveAll(byId.values());
        return categories.findByStoreIdOrderBySortOrderAscIdAsc(store.getId());
    }

    @Transactional
    public StoreCategory updateCategory(
            String storeId,
            UUID categoryId,
            UUID callerId,
            String rawName,
            String description,
            String imageUrl,
            Boolean visible,
            Integer sortOrder) {
        Store store = lookup.owned(storeId, callerId);
        StoreCategory cat = categories.findByIdAndStoreId(categoryId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store category not found"));
        String name = rawName == null ? cat.getName() : validateName(rawName);
        String img = imageUrl == null ? cat.getImageUrl() : validateImage(imageUrl);
        cat.update(
                name,
                description == null ? cat.getDescription() : trimToNull(description),
                img,
                visible == null ? cat.isVisible() : visible,
                sortOrder == null ? cat.getSortOrder() : sortOrder);
        return categories.save(cat);
    }

    @Transactional
    public void deleteCategory(String storeId, UUID categoryId, UUID callerId) {
        Store store = lookup.owned(storeId, callerId);
        StoreCategory cat = categories.findByIdAndStoreId(categoryId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store category not found"));
        categories.delete(cat);
    }

    @Transactional
    public StoreSubcategory createSubcategory(String storeId, UUID categoryId, UUID callerId, String rawName) {
        Store store = lookup.owned(storeId, callerId);
        StoreCategory cat = categories.findByIdAndStoreId(categoryId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store category not found"));
        String name = validateName(rawName);
        String slug = uniqueSubSlug(cat.getId(), slugify(name));
        int nextOrder = subcategories.findByStoreCategoryIdOrderBySortOrderAscIdAsc(cat.getId()).size();
        return subcategories.save(new StoreSubcategory(ids.nextId(), cat.getId(), name, slug, nextOrder));
    }

    @Transactional
    public StoreCategory reorderSubcategories(
            String storeId, UUID categoryId, UUID callerId, List<UUID> orderedIds) {
        Store store = lookup.owned(storeId, callerId);
        StoreCategory cat = categories.findByIdAndStoreId(categoryId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store category not found"));
        if (orderedIds == null || orderedIds.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid orderedIds",
                    Map.of("orderedIds", "must not be empty"));
        }
        Map<UUID, StoreSubcategory> byId = subcategories
                .findByStoreCategoryIdOrderBySortOrderAscIdAsc(cat.getId()).stream()
                .collect(Collectors.toMap(StoreSubcategory::getId, Function.identity()));
        for (int i = 0; i < orderedIds.size(); i++) {
            UUID id = orderedIds.get(i);
            StoreSubcategory sub = byId.get(id);
            if (sub == null) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Unknown subcategory id",
                        Map.of("orderedIds", "unknown subcategory id " + id));
            }
            sub.setSortOrder(i);
        }
        subcategories.saveAll(byId.values());
        return categories.findByIdAndStoreId(cat.getId(), store.getId()).orElse(cat);
    }

    @Transactional
    public StoreSubcategory updateSubcategory(
            String storeId,
            UUID categoryId,
            UUID subcategoryId,
            UUID callerId,
            String rawName,
            Boolean visible,
            Integer sortOrder) {
        Store store = lookup.owned(storeId, callerId);
        if (!categories.existsByIdAndStoreId(categoryId, store.getId())) {
            throw new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store category not found");
        }
        StoreSubcategory sub = subcategories.findByIdAndStoreCategoryId(subcategoryId, categoryId)
                .orElseThrow(() -> new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store subcategory not found"));
        String name = rawName == null ? sub.getName() : validateName(rawName);
        sub.update(name, visible == null ? sub.isVisible() : visible,
                sortOrder == null ? sub.getSortOrder() : sortOrder);
        return subcategories.save(sub);
    }

    @Transactional
    public void deleteSubcategory(String storeId, UUID categoryId, UUID subcategoryId, UUID callerId) {
        Store store = lookup.owned(storeId, callerId);
        if (!categories.existsByIdAndStoreId(categoryId, store.getId())) {
            throw new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store category not found");
        }
        StoreSubcategory sub = subcategories.findByIdAndStoreCategoryId(subcategoryId, categoryId)
                .orElseThrow(() -> new PlatformException(ErrorCode.CATEGORY_NOT_FOUND, "Store subcategory not found"));
        subcategories.delete(sub);
    }

    private String uniqueCategorySlug(UUID storeId, String base) {
        String candidate = base;
        int suffix = 2;
        while (categories.existsByStoreIdAndSlug(storeId, candidate)) {
            candidate = base + "-" + suffix;
            suffix++;
        }
        return candidate;
    }

    private String uniqueSubSlug(UUID categoryId, String base) {
        String candidate = base;
        int suffix = 2;
        while (subcategories.existsByStoreCategoryIdAndSlug(categoryId, candidate)) {
            candidate = base + "-" + suffix;
            suffix++;
        }
        return candidate;
    }

    private static String validateName(String rawName) {
        String name = trimToNull(rawName);
        if (name == null || name.length() > 80) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid category name",
                    Map.of("name", "must be 1-80 characters"));
        }
        return name;
    }

    private static String validateImage(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        String url = MediaUrl.publicOrNull(rawUrl.trim());
        if (url == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid image URL",
                    Map.of("imageUrl", "must be an http/https URL"));
        }
        return url;
    }

    private static String slugify(String raw) {
        String ascii = Normalizer.normalize(raw.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        String slug = NON_ALNUM.matcher(ascii).replaceAll("-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "category" : slug;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
