package dev.khmercraft.catalog.domain;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Collections of BR-42. Two expand to categories, one caps the price, and three only decide the
 * order, which then replaces the {@code sort} parameter.
 */
public enum ProductCollection {
    HANDMADE_CRAFTS("handmade-crafts", List.of("Handmade Crafts", "Pottery", "Weaving", "Bamboo Products"), null),
    AGRO_PRODUCTS("agro-products", List.of("Rice Products", "Palm Sugar", "Local Food", "Dried Fruits"), null),
    UNDER_5("under-5", List.of(), new BigDecimal("5")),
    BEST_SELLERS("best-sellers", List.of(), null),
    NEW_ARRIVALS("new-arrivals", List.of(), null),
    TOP_PICKS("top-picks", List.of(), null);

    private final String key;
    private final List<String> categories;
    private final BigDecimal priceCap;

    ProductCollection(String key, List<String> categories, BigDecimal priceCap) {
        this.key = key;
        this.categories = categories;
        this.priceCap = priceCap;
    }

    public String key() {
        return key;
    }

    /** Categories the collection stands for; empty when it does not filter by category. */
    public List<String> categories() {
        return categories;
    }

    /** The stricter of the requested maximum and this collection's cap. */
    public BigDecimal capPrice(BigDecimal requestedMax) {
        if (priceCap == null) {
            return requestedMax;
        }
        return requestedMax == null ? priceCap : requestedMax.min(priceCap);
    }

    public static Optional<ProductCollection> fromKey(String key) {
        return Arrays.stream(values()).filter(collection -> collection.key.equals(key)).findFirst();
    }
}
