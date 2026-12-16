package dev.khmercraft.catalog.domain;

import java.util.Arrays;
import java.util.Optional;

/** The closed sort whitelist of BR-39. */
public enum ProductSort {
    NEWEST("newest"),
    PRICE_LOW("price-low"),
    PRICE_HIGH("price-high"),
    RATING("rating"),
    POPULAR("popular");

    private final String key;

    ProductSort(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static Optional<ProductSort> fromKey(String key) {
        return Arrays.stream(values()).filter(sort -> sort.key.equals(key)).findFirst();
    }
}
