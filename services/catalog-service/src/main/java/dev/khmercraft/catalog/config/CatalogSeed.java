package dev.khmercraft.catalog.config;

import dev.khmercraft.catalog.domain.Category;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.repo.CategoryRepository;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.common.domain.IdGenerator;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The §22.3 taxonomy and products, for the {@code dev} profile only. Safe to run again: a category
 * and a product are matched by slug, and an existing row is left as it is.
 */
@Component
@Profile("dev")
public class CatalogSeed implements CommandLineRunner {

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final IdGenerator idGenerator;

    public CatalogSeed(
            CategoryRepository categoryRepository,
            ProductRepository productRepository,
            IdGenerator idGenerator) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.idGenerator = idGenerator;
    }

    @Override
    public void run(String... args) {
        UUID handmade = seedCategory(null, "handmade-crafts", "Handmade Crafts", 10);
        UUID agro = seedCategory(null, "agro-products", "Agro Products", 20);
        seedCategory(handmade, "pottery", "Pottery", 11);
        seedCategory(handmade, "weaving", "Weaving", 12);
        seedCategory(handmade, "bamboo-products", "Bamboo Products", 13);
        seedCategory(agro, "rice-products", "Rice Products", 21);
        seedCategory(agro, "palm-sugar", "Palm Sugar", 22);
        seedCategory(agro, "local-food", "Local Food", 23);
        seedCategory(agro, "dried-fruits", "Dried Fruits", 24);

        UUID angkorStore = UUID.fromString("018f0000-0000-7000-8000-000000000001");
        UUID kampotStore = UUID.fromString("018f0000-0000-7000-8000-000000000002");
        UUID angkorSeller = UUID.fromString("018f0000-0000-7000-8000-000000000011");
        UUID kampotSeller = UUID.fromString("018f0000-0000-7000-8000-000000000012");

        seedProduct("Handwoven Silk Krama", "handwoven-silk-krama",
                "Weaving", "Silk", "Siem Reap", "Angkor Silk", angkorStore,
                angkorSeller, "Angkor Silk Studio", "42.00", null, 8, 31);
        seedProduct("Lotus Silk Scarf", "lotus-silk-scarf",
                "Weaving", "Silk", "Siem Reap", "Angkor Silk", angkorStore,
                angkorSeller, "Angkor Silk Studio", "29.00", "35.00", 12, 18);
        seedProduct("Bamboo Storage Basket", "bamboo-storage-basket",
                "Bamboo Products", "Baskets", "Siem Reap", "Angkor Silk", angkorStore,
                angkorSeller, "Angkor Silk Studio", "12.00", null, 25, 7);
        seedProduct("Wood-Fired Stoneware Bowl", "wood-fired-stoneware-bowl",
                "Pottery", "Stoneware", "Kampot", "Kampot Pottery", kampotStore,
                kampotSeller, "Kampot Pottery", "18.50", null, 15, 9);
        seedProduct("Kampot Palm Sugar (500 g)", "kampot-palm-sugar-500-g",
                "Palm Sugar", null, "Kampot", "Kampot Pottery", kampotStore,
                kampotSeller, "Kampot Pottery", "4.50", null, 60, 44);
        seedProduct("Jasmine Rice 5 kg", "jasmine-rice-5-kg",
                "Rice Products", null, "Kampot", "Kampot Pottery", kampotStore,
                kampotSeller, "Kampot Pottery", "9.75", null, 40, 22);
    }

    private UUID seedCategory(UUID parentId, String slug, String name, int sortOrder) {
        return categoryRepository.findBySlug(slug)
                .map(Category::getId)
                .orElseGet(() -> {
                    Category category = new Category(
                            idGenerator.nextId(), parentId, slug, name, sortOrder, true);
                    return categoryRepository.save(category).getId();
                });
    }

    private void seedProduct(
            String name,
            String slug,
            String category,
            String subcategory,
            String location,
            String sellerName,
            UUID storeId,
            UUID sellerUserId,
            String storeName,
            String price,
            String compareAtPrice,
            int stock,
            int soldCount) {
        if (productRepository.existsBySlug(slug)) {
            return;
        }
        Product product = new Product(
                idGenerator.nextId(),
                storeId,
                sellerUserId,
                sellerName,
                storeName,
                name,
                slug,
                "KhmerCraft " + name,
                new BigDecimal(price),
                compareAtPrice == null ? null : new BigDecimal(compareAtPrice),
                category,
                subcategory,
                location,
                "https://cdn.khmercraft.dev/products/" + slug + ".webp",
                "https://cdn.khmercraft.dev/products/" + slug + "-thumb.webp",
                ProductStatus.ACTIVE,
                stock,
                soldCount);
        productRepository.save(product);
    }
}
