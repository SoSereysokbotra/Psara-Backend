package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.catalog.config.CatalogSeed;
import dev.khmercraft.catalog.repo.CategoryRepository;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.catalog.service.CategoryTreeService;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

class CatalogSeedIT extends AbstractIntegrationTest {

    private static final List<String> SEEDED_SLUGS = List.of(
            "handwoven-silk-krama", "lotus-silk-scarf", "bamboo-storage-basket",
            "wood-fired-stoneware-bowl", "kampot-palm-sugar-500-g", "jasmine-rice-5-kg");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    @Autowired
    private CategoryTreeService categoryTree;

    @BeforeEach
    @AfterEach
    void emptyCatalog() {
        jdbcTemplate.update("DELETE FROM products");
        jdbcTemplate.update("DELETE FROM categories WHERE parent_id IS NOT NULL");
        jdbcTemplate.update("DELETE FROM categories");
    }

    @Test
    void testProfileDoesNotRunTheDevCatalogSeed() {
        assertThat(context.getBeanNamesForType(CatalogSeed.class)).isEmpty();
        assertThat(SEEDED_SLUGS).noneMatch(products::existsBySlug);
    }

    @Test
    void seedingTwiceLeavesOneCopyAndCountsProductsInTheTree() {
        CatalogSeed seed = new CatalogSeed(categories, products, new IdGenerator());
        seed.run();
        seed.run();

        assertThat(jdbcTemplate.queryForList("SELECT slug FROM products", String.class))
                .containsExactlyInAnyOrderElementsOf(SEEDED_SLUGS);
        assertThat(categoryTree.tree())
                .extracting(CategoryTreeService.Node::slug, CategoryTreeService.Node::productCount,
                        root -> root.children().stream().map(CategoryTreeService.Node::slug).toList())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                "handmade-crafts", 4L, List.of("pottery", "weaving", "bamboo-products")),
                        org.assertj.core.groups.Tuple.tuple(
                                "agro-products", 2L, List.of("rice-products", "palm-sugar")));
    }
}
