package dev.khmercraft.catalog.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.khmercraft.catalog.domain.Category;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.repo.CategoryProductCount;
import dev.khmercraft.catalog.repo.CategoryRepository;
import dev.khmercraft.catalog.repo.ProductRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CategoryTreeServiceTest {

    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final CategoryTreeService service = new CategoryTreeService(categories, products);

    private record Count(String getCategory, String getSubcategory, long getTotal) implements CategoryProductCount {
    }

    @Test
    void countsEachProductOnceForTheRootAndDropsEmptyNodes() {
        Category handmade = new Category(UUID.randomUUID(), null, "handmade-crafts", "Handmade Crafts", 1, true);
        Category weaving = new Category(UUID.randomUUID(), handmade.getId(), "weaving", "Weaving", 2, true);
        Category candles = new Category(UUID.randomUUID(), handmade.getId(), "candles-decor", "Candles & Decor", 3, true);
        Category pottery = new Category(UUID.randomUUID(), handmade.getId(), "pottery", "Pottery", 4, true);
        Category empty = new Category(UUID.randomUUID(), null, "empty", "Empty", 5, true);
        when(categories.findByVisibleTrueOrderBySortOrderAscNameAsc())
                .thenReturn(List.of(handmade, weaving, candles, pottery, empty));
        when(products.countByCategory(ProductStatus.ACTIVE)).thenReturn(List.of(
                new Count("Weaving", "Silk", 3),
                new Count("Handmade Crafts", "Candles / Decor", 2),
                new Count("Handmade Crafts", null, 1),
                new Count("Elsewhere", "Pottery", 9)));

        assertThat(service.tree()).singleElement().satisfies(root -> {
            assertThat(root.slug()).isEqualTo("handmade-crafts");
            assertThat(root.productCount()).isEqualTo(6);
            assertThat(root.children())
                    .extracting(CategoryTreeService.Node::slug, CategoryTreeService.Node::productCount)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("weaving", 3L),
                            org.assertj.core.groups.Tuple.tuple("candles-decor", 2L));
        });
    }
}
