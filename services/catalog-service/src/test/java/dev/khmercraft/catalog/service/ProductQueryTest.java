package dev.khmercraft.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.khmercraft.catalog.domain.ProductCollection;
import dev.khmercraft.catalog.domain.ProductSort;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ProductQueryTest {

    @Test
    void missingValuesGetTheDefaults() {
        ProductQuery query = ProductQuery.from(input(null, null, null, null, null, 1, 12, null), false);

        assertThat(query.sort()).isEqualTo(ProductSort.NEWEST);
        assertThat(query.status()).isEqualTo(ProductStatus.ACTIVE);
        assertThat(query.collection()).isNull();
        assertThat(query.priceMax()).isNull();
    }

    @Test
    void textIsTrimmedAndBlankMeansAbsent() {
        assertThat(ProductQuery.from(input("  silk ", null, null, null, null, 1, 12, null), false).search())
                .isEqualTo("silk");
        assertThat(ProductQuery.from(input("  ", " ", null, null, " ", 1, 12, " "), false).search()).isNull();
    }

    @Test
    void underFiveCapsTheEffectiveMaximum() {
        ProductQuery query = ProductQuery.from(
                input(null, "under-5", null, BigDecimal.valueOf(100), "newest", 1, 12, null), false);

        assertThat(query.collection()).isEqualTo(ProductCollection.UNDER_5);
        assertThat(query.priceMax()).isEqualByComparingTo("5");
        assertThat(query.status()).isEqualTo(ProductStatus.ACTIVE);
    }

    @Test
    void invalidPagingPriceTextAndCollectionAreValidationErrors() {
        assertRejected(input(null, null, null, null, null, 0, 12, null), "page");
        assertRejected(input(null, null, null, null, null, 1, 0, null), "limit");
        assertRejected(input(null, null, null, null, null, 1, 61, null), "limit");
        assertRejected(input(null, null, BigDecimal.valueOf(-1), null, null, 1, 12, null), "priceMin");
        assertRejected(input(null, null, null, BigDecimal.valueOf(1_000_001), null, 1, 12, null), "priceMax");
        assertRejected(input(null, null, BigDecimal.TEN, BigDecimal.ONE, null, 1, 12, null), "priceMin");
        assertRejected(input(null, "unknown", null, null, null, 1, 12, null), "collection");
        assertRejected(input(null, null, null, null, null, 1, 12, "SOLD"), "status");
        assertRejected(input("x".repeat(121), null, null, null, null, 1, 12, null), "search");
    }

    @Test
    void anUnknownSortHasItsOwnError() {
        assertThatThrownBy(() -> ProductQuery.from(input(null, null, null, null, "name", 1, 12, null), false))
                .isInstanceOfSatisfying(PlatformException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.INVALID_SORT_FIELD));
    }

    @Test
    void onlyAnAdminChoosesTheStatus() {
        ProductQuery.Input drafts = input(null, null, null, null, null, 1, 12, "DRAFT");
        assertThat(ProductQuery.from(drafts, false).status()).isEqualTo(ProductStatus.ACTIVE);
        assertThat(ProductQuery.from(drafts, true).status()).isEqualTo(ProductStatus.DRAFT);
    }

    private static void assertRejected(ProductQuery.Input input, String field) {
        assertThatThrownBy(() -> ProductQuery.from(input, false))
                .isInstanceOfSatisfying(PlatformException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(error.details().toString()).contains(field);
                });
    }

    private static ProductQuery.Input input(String search, String collection, BigDecimal priceMin,
            BigDecimal priceMax, String sort, int page, int limit, String status) {
        return new ProductQuery.Input(
                search, null, null, null, null, collection, priceMin, priceMax, sort, page, limit, status);
    }
}
