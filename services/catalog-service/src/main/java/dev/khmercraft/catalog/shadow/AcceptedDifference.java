package dev.khmercraft.catalog.shadow;

/** Every way in which the catalog may answer differently from the legacy API, and the rule that says so. */
enum AcceptedDifference {
    ORDER_OF_EQUAL_ROWS("Rows with equal sort values may come in another order (PHASE-P2 §6)"),
    RELATED_NAME("The detail field relatedProducts is named related (§19.6, §20.2)"),
    DETAIL_HAS_IMAGE("The detail has every field of a list item, so also hasImage (§19.6)"),
    EFFECTIVE_PRICE_CAP("appliedFilters.priceMax shows the under-5 cap (CAT-7)"),
    CATEGORY_SHAPE("Categories carry name, slug, productCount and subcategories only (§20.2)"),
    EMPTY_CATEGORIES("Categories without a published product are left out (§9 feature 20)"),
    UNPUBLISHED_HIDDEN("An unpublished product is 404 for the public (CAT-9) and cannot be listed (Q-63)"),
    NAME_FILTER("A Khmer name, or one that starts or ends with punctuation, matches itself (BR-41); the legacy "
            + "pattern never found it"),
    UNKNOWN_SORT("An unknown sort key is 400 INVALID_SORT_FIELD (PHASE-P2 §5)"),
    IMAGE_CODE("A missing photo is IMAGE_NOT_FOUND (§20.2)");

    private final String reason;

    AcceptedDifference(String reason) {
        this.reason = reason;
    }

    String reason() {
        return reason;
    }
}
