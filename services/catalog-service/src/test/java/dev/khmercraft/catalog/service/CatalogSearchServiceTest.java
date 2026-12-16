package dev.khmercraft.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

class CatalogSearchServiceTest {

    private ProductRepository products;
    private CatalogSearchService service;

    @BeforeEach
    void setUp() {
        products = mock(ProductRepository.class);
        service = new CatalogSearchService(products);
    }

    /** BR-39 and BR-42: an ordering collection wins over the sort; the id ends every order. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "newest    |                | createdAt: DESC,id: ASC",
        "price-low |                | price: ASC,id: ASC",
        "price-high|                | price: DESC,id: ASC",
        "rating    |                | rating: DESC,reviewCount: DESC,id: ASC",
        "popular   |                | soldCount: DESC,rating: DESC,id: ASC",
        "price-low | best-sellers   | soldCount: DESC,rating: DESC,id: ASC",
        "price-low | new-arrivals   | createdAt: DESC,id: ASC",
        "price-low | top-picks      | rating: DESC,soldCount: DESC,id: ASC",
        "price-low | handmade-crafts| price: ASC,id: ASC",
        "price-low | under-5        | price: ASC,id: ASC"
    })
    void listUsesTheOrderOfTheSortOrCollection(String sort, String collection, String expected) {
        when(products.findAll(any(Specification.class), any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));

        service.list(ProductQuery.from(new ProductQuery.Input("silk", "Weaving", "Silk", UUID.randomUUID(), "Siem Reap",
                collection, BigDecimal.ONE, BigDecimal.TEN, sort, 3, 12, null), false));

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(products).findAll(any(Specification.class), page.capture());
        assertThat(page.getValue().getSort()).hasToString(expected);
        assertThat(page.getValue().getOffset()).isEqualTo(24);
    }

    @Test
    void detailAcceptsSlugAndUuidAndRejectsUnknown() {
        Product product = product("https://cdn.khmercraft.dev/silk-thumb.webp");
        when(products.findBySlugAndStatus(product.getSlug(), ProductStatus.ACTIVE)).thenReturn(Optional.of(product));
        when(products.findByIdAndStatus(product.getId(), ProductStatus.ACTIVE)).thenReturn(Optional.of(product));

        assertThat(service.detail(product.getSlug())).isEqualTo(product);
        assertThat(service.detail(product.getId().toString())).isEqualTo(product);
        assertFails(() -> service.detail("missing-product"), ErrorCode.PRODUCT_NOT_FOUND);
        assertFails(() -> service.detail(UUID.randomUUID().toString()), ErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    void relatedReadsEightProductsBestRatedFirst() {
        Product product = product(null);
        when(products.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(product)));

        assertThat(service.related(product)).containsExactly(product);

        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(products).findAll(any(Specification.class), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(8);
        assertThat(page.getValue().getSort()).hasToString("rating: DESC,soldCount: DESC,id: ASC");
    }

    @Test
    void cardImageIsTheThumbnailAndItsAbsenceHasItsOwnError() {
        Product withPhoto = product("https://cdn.khmercraft.dev/silk-thumb.webp");
        when(products.findBySlugAndStatus("with-photo", ProductStatus.ACTIVE)).thenReturn(Optional.of(withPhoto));
        Product without = product(null);
        when(products.findBySlugAndStatus("without", ProductStatus.ACTIVE)).thenReturn(Optional.of(without));

        assertThat(service.cardImageUrl("with-photo")).isEqualTo("https://cdn.khmercraft.dev/silk-thumb.webp");
        assertFails(() -> service.cardImageUrl("without"), ErrorCode.IMAGE_NOT_FOUND);
        assertFails(() -> service.cardImageUrl("missing"), ErrorCode.PRODUCT_NOT_FOUND);
    }

    private static void assertFails(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(PlatformException.class,
                error -> assertThat(error.errorCode()).isEqualTo(code));
    }

    private static Product product(String thumbnail) {
        return new Product(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Angkor Silk", "Angkor Silk Studio", "Handwoven Silk", "handwoven-silk", "Description",
                new BigDecimal("42.00"), null, "Weaving", "Silk", "Siem Reap",
                null, thumbnail, ProductStatus.ACTIVE, 8, 31);
    }
}
