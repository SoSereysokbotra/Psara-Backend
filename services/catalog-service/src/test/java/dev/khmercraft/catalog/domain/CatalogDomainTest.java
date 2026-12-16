package dev.khmercraft.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CatalogDomainTest {

    @Test
    void productExposesAllCatalogFieldsAndLifecycleTimestamps() {
        UUID id = UUID.randomUUID();
        UUID storeId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        Product product = new Product(
                id, storeId, sellerId, "Angkor Silk", "Angkor Silk Studio",
                "Handwoven Silk", "handwoven-silk", "Silk description",
                new BigDecimal("42.00"), new BigDecimal("48.00"),
                "Weaving", "Silk", "Siem Reap",
                "https://cdn.khmercraft.dev/silk.webp",
                "https://cdn.khmercraft.dev/silk-thumb.webp",
                ProductStatus.ACTIVE, 8, 31);
        product.onCreate();

        assertThat(product.getId()).isEqualTo(id);
        assertThat(product.getLegacyId()).as("only the migration sets it").isNull();
        assertThat(product.getStoreId()).isEqualTo(storeId);
        assertThat(product.getSellerUserId()).isEqualTo(sellerId);
        assertThat(product.getSellerName()).isEqualTo("Angkor Silk");
        assertThat(product.getStoreName()).isEqualTo("Angkor Silk Studio");
        assertThat(product.getName()).isEqualTo("Handwoven Silk");
        assertThat(product.getSlug()).isEqualTo("handwoven-silk");
        assertThat(product.getDescription()).isEqualTo("Silk description");
        assertThat(product.getPrice()).isEqualByComparingTo("42.00");
        assertThat(product.getCompareAtPrice()).isEqualByComparingTo("48.00");
        assertThat(product.getCategory()).isEqualTo("Weaving");
        assertThat(product.getSubcategory()).isEqualTo("Silk");
        assertThat(product.getLocation()).isEqualTo("Siem Reap");
        assertThat(product.getImageUrl()).startsWith("https://");
        assertThat(product.getThumbnailUrl()).contains("thumb");
        assertThat(product.getStatus()).isEqualTo(ProductStatus.ACTIVE);
        assertThat(product.getRating()).isNotNull();
        assertThat(product.getReviewCount()).isZero();
        assertThat(product.getStock()).isEqualTo(8);
        assertThat(product.getSoldCount()).isEqualTo(31);
        assertThat(product.getWarehouseId()).isNull();
        assertThat(product.getCreatedAt()).isNotNull();
        assertThat(product.getUpdatedAt()).isEqualTo(product.getCreatedAt());
        assertThat(product.getImages()).isEmpty();
        assertThat(product.getVariants()).isEmpty();
    }

    @Test
    void cardPhotoPrefersTheThumbnailAndThePagePhotoTheFullSize() {
        Product both = withPhotos("https://cdn/full.webp", "https://cdn/thumb.webp");
        assertThat(both.cardImage()).contains("https://cdn/thumb.webp");
        assertThat(both.mainImage()).contains("https://cdn/full.webp");
        assertThat(both.hasImage()).isTrue();

        assertThat(withPhotos("https://cdn/full.webp", null).cardImage()).contains("https://cdn/full.webp");
        assertThat(withPhotos(null, null).cardImage()).isEmpty();
        assertThat(withPhotos(null, null).hasImage()).isFalse();
        assertThat(withPhotos("data:image/png;base64,AAAA", null).mainImage()).as("A-15").isEmpty();
    }

    private static Product withPhotos(String image, String thumbnail) {
        return new Product(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Seller", "Store", "Name", "name", "Description",
                new BigDecimal("10.00"), null, "Category", null, null,
                image, thumbnail, ProductStatus.ACTIVE, 0, 0);
    }

    @Test
    void categoryAndMediaValueObjectsExposeTheirFields() {
        UUID parentId = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        Category category = new Category(id, parentId, "weaving", "Weaving", 12, true);

        assertThat(category.getId()).isEqualTo(id);
        assertThat(category.getParentId()).isEqualTo(parentId);
        assertThat(category.getSlug()).isEqualTo("weaving");
        assertThat(category.getName()).isEqualTo("Weaving");
        assertThat(category.getSortOrder()).isEqualTo(12);
        assertThat(category.isVisible()).isTrue();

        Product product = new Product(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Seller", "Store", "Name", "name", "Description",
                new BigDecimal("10.00"), null, "Category", null, null,
                null, null, ProductStatus.ACTIVE, 0, 0);
        ProductImage image = new ProductImage(
                UUID.randomUUID(), product, "https://cdn/image.webp",
                "https://cdn/thumb.webp", 2);
        ProductVariant variant = new ProductVariant(
                UUID.randomUUID(), product, "Blue", "https://cdn/blue.webp", 1);

        assertThat(image.getUrl()).startsWith("https://");
        assertThat(image.getThumbnailUrl()).contains("thumb");
        assertThat(image.getSortOrder()).isEqualTo(2);
        assertThat(variant.getLabel()).isEqualTo("Blue");
        assertThat(variant.getImageUrl()).contains("blue");
        assertThat(variant.getSortOrder()).isEqualTo(1);
    }
}
