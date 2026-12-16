package dev.khmercraft.catalog.migration;

import dev.khmercraft.catalog.domain.MediaUrl;
import dev.khmercraft.catalog.domain.ProductStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.bson.Document;

/**
 * Converts a document of the legacy {@code products} collection ({@code apps/api/models/Product.ts}).
 * The store is in {@code sellerId} and the owner in {@code sellerUserId}. Photos kept as data URIs are
 * written to files and replaced by their URL.
 */
final class LegacyProductMapper {

    private final Path mediaDirectory;
    private final String mediaBaseUrl;
    private final Consumer<String> skippedMedia;

    /** @param skippedMedia told about every photo that cannot be carried over, as {@code <id> <field>: reason} */
    LegacyProductMapper(Path mediaDirectory, String mediaBaseUrl, Consumer<String> skippedMedia) {
        this.mediaDirectory = mediaDirectory;
        this.mediaBaseUrl = mediaBaseUrl;
        this.skippedMedia = skippedMedia;
    }

    /** @throws IllegalArgumentException when the product cannot be stored, with the reason */
    LegacyProduct map(Document source) {
        String legacyId = String.valueOf(source.get("_id"));
        List<LegacyProduct.Image> images = images(source, legacyId);
        String main = media(text(source, "image"), legacyId, "image");
        Instant createdAt = time(source, "createdAt");
        return new LegacyProduct(
                field("_id", () -> LegacyIds.toUuid(legacyId, LegacyIds.PRODUCT)),
                legacyId,
                required("sellerId", reference(source, "sellerId", LegacyIds.STORE)),
                required("sellerUserId", reference(source, "sellerUserId", LegacyIds.USER)),
                required("sellerName", text(source, "sellerName")),
                text(source, "storeName"),
                required("name", text(source, "name")),
                required("slug", text(source, "slug")),
                orEmpty(text(source, "description")),
                price(source),
                compareAtPrice(source),
                required("category", text(source, "category")),
                text(source, "subcategory"),
                reference(source, "storeCategoryId", LegacyIds.STORE_CATEGORY),
                reference(source, "storeSubcategoryId", LegacyIds.STORE_SUBCATEGORY),
                orEmpty(text(source, "location")),
                main != null || images.isEmpty() ? main : images.getFirst().url(),
                media(text(source, "thumbnail"), legacyId, "thumb"),
                field("status", () -> ProductStatus.valueOf(required("status", text(source, "status")))),
                decimal(source, "rating", 1, BigDecimal.ZERO),
                count(source, "reviewCount"),
                count(source, "stock"),
                count(source, "soldCount"),
                reference(source, "warehouseId", LegacyIds.WAREHOUSE),
                required("createdAt", createdAt),
                source.get("updatedAt") == null ? createdAt : time(source, "updatedAt"),
                images,
                variants(source, legacyId));
    }

    private List<LegacyProduct.Image> images(Document source, String legacyId) {
        List<LegacyProduct.Image> images = new ArrayList<>();
        List<String> values = source.getList("images", String.class, List.of());
        for (int i = 0; i < values.size(); i++) {
            String url = media(values.get(i), legacyId, "image-" + i);
            if (url != null) {
                images.add(new LegacyProduct.Image(LegacyIds.imageId(legacyId, i), url));
            }
        }
        return images;
    }

    private List<LegacyProduct.Variant> variants(Document source, String legacyId) {
        List<LegacyProduct.Variant> variants = new ArrayList<>();
        List<Document> values = source.getList("variants", Document.class, List.of());
        for (int i = 0; i < values.size(); i++) {
            String url = media(text(values.get(i), "image"), legacyId, "variant-" + i);
            if (url != null) {
                variants.add(new LegacyProduct.Variant(LegacyIds.variantId(legacyId, i),
                        required("variants.label", text(values.get(i), "label")), url));
            }
        }
        return variants;
    }

    private String media(String value, String legacyId, String name) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            if (CatalogDataUriExtractor.isDataUri(value)) {
                Path file = CatalogDataUriExtractor.extract(value, legacyId + "-" + name, mediaDirectory).file();
                return mediaBaseUrl + "/" + file.getFileName();
            }
            if (MediaUrl.publicOrNull(value) != null) {
                return value;
            }
            skippedMedia.accept(legacyId + " " + name + ": is neither a data URI nor a URL");
        } catch (IllegalArgumentException unusable) {
            skippedMedia.accept(legacyId + " " + name + ": " + unusable.getMessage());
        }
        return null;
    }

    private static BigDecimal price(Document source) {
        BigDecimal price = required("price", decimal(source, "price", 2, null));
        if (price.signum() <= 0) {
            throw new IllegalArgumentException("price must be above zero");
        }
        return price;
    }

    /** Zero means "no former price"; the legacy API only accepts amounts above zero. */
    private static BigDecimal compareAtPrice(Document source) {
        BigDecimal price = decimal(source, "compareAtPrice", 2, null);
        return price == null || price.signum() == 0 ? null : price;
    }

    private static BigDecimal decimal(Document source, String key, int scale, BigDecimal missing) {
        Object value = source.get(key);
        if (value == null) {
            return missing;
        }
        // The text form of a double is the shortest one that identifies it, so 12.1 stays 12.1.
        return field(key, () -> new BigDecimal(value.toString()).setScale(scale, RoundingMode.HALF_UP));
    }

    private static int count(Document source, String key) {
        Object value = source.get(key);
        return value == null ? 0 : field(key, () -> new BigDecimal(value.toString()).intValueExact());
    }

    private static Instant time(Document source, String key) {
        return source.get(key) instanceof Date date ? date.toInstant() : null;
    }

    private static UUID reference(Document source, String key, int kind) {
        Object value = source.get(key);
        return value == null ? null : field(key, () -> LegacyIds.toUuid(value.toString(), kind));
    }

    private static String text(Document source, String key) {
        Object value = source.get(key);
        return value == null ? null : value.toString();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static <T> T required(String key, T value) {
        if (value == null || value instanceof String text && text.isBlank()) {
            throw new IllegalArgumentException(key + " is missing");
        }
        return value;
    }

    private static <T> T field(String key, java.util.function.Supplier<T> conversion) {
        try {
            return conversion.get();
        } catch (ArithmeticException | IllegalArgumentException invalid) {
            String reason = String.valueOf(invalid.getMessage());
            throw new IllegalArgumentException(reason.startsWith(key) ? reason : key + " " + reason, invalid);
        }
    }
}
