package dev.khmercraft.store.migration;

import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.common.migration.LegacyMedia;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Writes one document of each legacy collection to its table, with every child row (spec §6.5). The
 * fields are those of {@code apps/api/models}; the collection named {@code sellers} holds the stores.
 * Each method returns the number of rows it changed.
 */
final class LegacyStoreImporter {

    private static final List<String> BY_LEGACY_ID = List.of("legacy_id");

    private final TableWriter tables;
    private final LegacyMedia media;

    LegacyStoreImporter(TableWriter tables, LegacyMedia media) {
        this.tables = tables;
        this.media = media;
    }

    int store(LegacyDocument store) {
        Map<String, Object> row = row(store, LegacyIds.STORE);
        row.put("user_id", store.requiredReference("userId", LegacyIds.USER));
        row.put("store_name", store.requiredText("storeName"));
        row.put("slug", store.requiredText("slug"));
        row.put("store_description", store.text("storeDescription"));
        row.put("store_tagline", store.text("storeTagline"));
        row.put("announcement", store.text("announcement"));
        row.put("theme", store.text("theme", "FOREST"));
        row.put("appearance", tables.json(store.source().get("appearance")));
        row.put("show_contact", store.flag("showContact", false));
        row.put("featured_product_ids", tables.json(store.references("featuredProductIds", LegacyIds.PRODUCT)));
        row.put("avatar_url", media.toUrl(store.text("storeAvatarUrl"), store.legacyId(), "avatar"));
        row.put("cover_urls", tables.json(covers(store)));
        row.put("subscription_plan", store.text("subscriptionPlan", "STARTER"));
        row.put("plan_expires_at", store.time("planExpiresAt"));
        row.put("payment_method", store.text("paymentMethod"));
        row.put("onboarding_status", store.text("onboardingStatus", "PENDING"));
        row.put("location", store.text("location"));
        row.put("phone_number", store.text("phoneNumber"));
        row.put("verification_status", store.text("verificationStatus", "UNVERIFIED"));
        row.put("verified_at", store.time("verifiedAt"));
        row.put("category", store.text("category"));
        row.put("pos_khqr", tables.json(store.source().get("posKhqr")));
        row.put("rating", store.oneDecimal("rating"));
        row.put("review_count", store.number("reviewCount"));
        return tables.upsert("stores", BY_LEGACY_ID, row);
    }

    private List<String> covers(LegacyDocument store) {
        List<String> covers = new ArrayList<>();
        List<String> sources = store.texts("storeCoverImages");
        for (int i = 0; i < sources.size(); i++) {
            String url = media.toUrl(sources.get(i), store.legacyId(), "cover-" + i);
            if (url != null) {
                covers.add(url);
            }
        }
        return covers;
    }

    int application(LegacyDocument application) {
        Map<String, Object> row = row(application, LegacyIds.SELLER_APPLICATION);
        row.put("user_id", application.requiredReference("userId", LegacyIds.USER));
        row.put("first_name", application.requiredText("firstName"));
        row.put("last_name", application.requiredText("lastName"));
        row.put("phone_number", application.requiredText("phoneNumber"));
        row.put("province", application.requiredText("province"));
        row.put("primary_category", application.requiredText("primaryCategory"));
        row.put("status", application.text("status", "SUBMITTED"));
        row.put("submitted_at", application.requiredTime("submittedAt"));
        row.put("reviewed_by", application.reference("reviewedBy", LegacyIds.USER));
        row.put("reviewed_at", application.time("reviewedAt"));
        row.put("rejection_reason", application.text("rejectionReason"));
        row.put("admin_notes", application.text("adminNotes"));
        return tables.upsert("seller_applications", BY_LEGACY_ID, row);
    }

    int category(LegacyDocument category) {
        Map<String, Object> row = storefrontRow(category, LegacyIds.STORE_CATEGORY);
        row.put("image_url", media.toUrl(category.text("imageUrl"), category.legacyId(), "category"));
        int changes = tables.upsert("store_categories", BY_LEGACY_ID, row);

        UUID id = category.id(LegacyIds.STORE_CATEGORY);
        List<LegacyDocument> subcategories = category.children("subcategories");
        changes += tables.deleteOthers("store_subcategories", "store_category_id", id, "id",
                subcategories.stream().map(child -> child.id(LegacyIds.STORE_SUBCATEGORY)).toList());
        for (LegacyDocument subcategory : subcategories) {
            Map<String, Object> child = new LinkedHashMap<>();
            child.put("id", subcategory.id(LegacyIds.STORE_SUBCATEGORY));
            child.put("store_category_id", id);
            child.put("name", subcategory.requiredText("name"));
            child.put("slug", subcategory.requiredText("slug"));
            child.put("visible", subcategory.flag("visible", true));
            child.put("sort_order", subcategory.number("sortOrder"));
            changes += tables.upsert("store_subcategories", List.of("id"), child);
        }
        return changes;
    }

    int collection(LegacyDocument collection) {
        Map<String, Object> row = storefrontRow(collection, LegacyIds.STORE_COLLECTION);
        row.put("cover_image", media.toUrl(collection.text("coverImage"), collection.legacyId(), "collection"));
        int changes = tables.upsert("store_collections", BY_LEGACY_ID, row);

        UUID id = collection.id(LegacyIds.STORE_COLLECTION);
        List<UUID> products = collection.references("productIds", LegacyIds.PRODUCT);
        changes += tables.deleteOthers("store_collection_products", "collection_id", id, "product_id", products);
        for (int i = 0; i < products.size(); i++) {
            Map<String, Object> child = new LinkedHashMap<>();
            child.put("collection_id", id);
            child.put("product_id", products.get(i));
            child.put("sort_order", i);
            changes += tables.upsert("store_collection_products", List.of("collection_id", "product_id"), child);
        }
        return changes;
    }

    int warehouse(LegacyDocument warehouse) {
        Map<String, Object> row = row(warehouse, LegacyIds.WAREHOUSE);
        row.put("store_id", warehouse.requiredReference("storeId", LegacyIds.STORE));
        row.put("name", warehouse.requiredText("name"));
        row.put("type", warehouse.text("type", "SHOP"));
        row.put("province", warehouse.requiredText("province"));
        row.put("district", warehouse.text("district"));
        row.put("commune", warehouse.text("commune"));
        row.put("address_line", warehouse.text("addressLine"));
        row.put("notes", warehouse.text("notes"));
        row.put("contact_name", warehouse.text("contactName"));
        row.put("phone_number", warehouse.text("phoneNumber"));
        row.put("opening_hours", warehouse.text("openingHours"));
        row.put("is_default", warehouse.flag("isDefault", false));
        row.put("is_active", warehouse.flag("isActive", true));
        return tables.upsert("warehouses", BY_LEGACY_ID, row);
    }

    /** What a category and a collection have in common. */
    private static Map<String, Object> storefrontRow(LegacyDocument source, int kind) {
        Map<String, Object> row = row(source, kind);
        row.put("store_id", source.requiredReference("storeId", LegacyIds.STORE));
        row.put("name", source.requiredText("name"));
        row.put("slug", source.requiredText("slug"));
        row.put("description", source.text("description"));
        row.put("visible", source.flag("visible", true));
        row.put("sort_order", source.number("sortOrder"));
        return row;
    }

    private static Map<String, Object> row(LegacyDocument source, int kind) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", source.id(kind));
        row.put("legacy_id", source.legacyId());
        row.put("created_at", source.requiredTime("createdAt"));
        row.put("updated_at", source.time(source.time("updatedAt") == null ? "createdAt" : "updatedAt"));
        return row;
    }
}
