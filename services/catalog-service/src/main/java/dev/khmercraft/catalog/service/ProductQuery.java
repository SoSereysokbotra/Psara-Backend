package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.domain.ProductCollection;
import dev.khmercraft.catalog.domain.ProductSort;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A validated product list request: §19.5 limits, BR-38 defaults, BR-39 sort keys and BR-42
 * collections. Text limits (search 120, names 80) are the legacy API's.
 *
 * @param priceMax the effective maximum, after the {@code under-5} cap
 * @param sort the requested sort; an ordering collection still wins when the list is read
 * @param status the status the caller may see, see {@link #visibleStatus}
 */
public record ProductQuery(
        String search,
        String category,
        String subcategory,
        UUID storeId,
        String location,
        ProductCollection collection,
        BigDecimal priceMin,
        BigDecimal priceMax,
        ProductSort sort,
        ProductStatus status,
        int page,
        int limit) {

    private static final int MAX_LIMIT = 60;
    private static final int MAX_SEARCH_LENGTH = 120;
    private static final int MAX_NAME_LENGTH = 80;
    private static final BigDecimal MAX_PRICE = new BigDecimal("1000000");

    /** Request values as received, before validation. */
    public record Input(
            String search,
            String category,
            String subcategory,
            UUID storeId,
            String location,
            String collection,
            BigDecimal priceMin,
            BigDecimal priceMax,
            String sort,
            int page,
            int limit,
            String status) {
    }

    /**
     * @param admin whether the caller is an ADMIN, the only role that may list unpublished products here
     * @throws PlatformException {@code 422 VALIDATION_ERROR}, or {@code 400 INVALID_SORT_FIELD} for a sort
     *     key outside the whitelist
     */
    public static ProductQuery from(Input input, boolean admin) {
        Map<String, String> violations = new LinkedHashMap<>();
        String search = text("search", input.search(), MAX_SEARCH_LENGTH, violations);
        String category = text("category", input.category(), MAX_NAME_LENGTH, violations);
        String subcategory = text("subcategory", input.subcategory(), MAX_NAME_LENGTH, violations);
        String location = text("location", input.location(), MAX_NAME_LENGTH, violations);
        checkRange(input, violations);

        String collectionKey = trimmed(input.collection());
        Optional<ProductCollection> collection = ProductCollection.fromKey(collectionKey);
        if (collectionKey != null && collection.isEmpty()) {
            violations.put("collection", "is not a known collection");
        }
        String statusName = trimmed(input.status());
        Optional<ProductStatus> status =
                Arrays.stream(ProductStatus.values()).filter(value -> value.name().equals(statusName)).findFirst();
        if (statusName != null && status.isEmpty()) {
            violations.put("status", "must be ACTIVE, DRAFT or ARCHIVED");
        }
        if (!violations.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid product filters", violations);
        }

        String sortKey = trimmed(input.sort());
        ProductSort sort = sortKey == null
                ? ProductSort.NEWEST
                : ProductSort.fromKey(sortKey).orElseThrow(() ->
                        new PlatformException(ErrorCode.INVALID_SORT_FIELD, "Unknown sort field"));
        return new ProductQuery(
                search, category, subcategory, input.storeId(), location, collection.orElse(null),
                input.priceMin(),
                collection.map(value -> value.capPrice(input.priceMax())).orElse(input.priceMax()),
                sort, visibleStatus(status, admin), input.page(), input.limit());
    }

    // TODO(decision): the legacy API lets anyone list DRAFT products with ?status=DRAFT. Default applied:
    // only an ADMIN may; everyone else gets ACTIVE products. See docs/decisions/open-questions.md Q-63.
    private static ProductStatus visibleStatus(Optional<ProductStatus> requested, boolean admin) {
        return admin ? requested.orElse(ProductStatus.ACTIVE) : ProductStatus.ACTIVE;
    }

    private static void checkRange(Input input, Map<String, String> violations) {
        if (input.page() < 1) {
            violations.put("page", "must be 1 or greater");
        }
        if (input.limit() < 1 || input.limit() > MAX_LIMIT) {
            violations.put("limit", "must be between 1 and " + MAX_LIMIT);
        }
        checkPrice("priceMin", input.priceMin(), violations);
        checkPrice("priceMax", input.priceMax(), violations);
        if (input.priceMin() != null && input.priceMax() != null
                && input.priceMin().compareTo(input.priceMax()) > 0) {
            violations.putIfAbsent("priceMin", "cannot be greater than priceMax");
        }
    }

    private static void checkPrice(String field, BigDecimal price, Map<String, String> violations) {
        if (price != null && (price.signum() < 0 || price.compareTo(MAX_PRICE) > 0)) {
            violations.put(field, "must be between 0 and 1000000");
        }
    }

    private static String text(String field, String value, int maxLength, Map<String, String> violations) {
        String text = trimmed(value);
        if (text != null && text.length() > maxLength) {
            violations.put(field, "must be at most " + maxLength + " characters");
        }
        return text;
    }

    private static String trimmed(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
