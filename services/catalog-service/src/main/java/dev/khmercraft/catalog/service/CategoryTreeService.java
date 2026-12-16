package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.domain.CatalogNames;
import dev.khmercraft.catalog.domain.Category;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.repo.CategoryProductCount;
import dev.khmercraft.catalog.repo.CategoryRepository;
import dev.khmercraft.catalog.repo.ProductRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The marketplace category tree with the number of published products per node (§20.2). Two queries,
 * whatever the size of the tree. Nodes without a published product are left out (§9 feature 20).
 *
 * <p>A product names its category and subcategory as text. It counts for a child either when its
 * category is the parent and its subcategory is the child (Weaving, Scarves), or when its category
 * is the child itself (Handmade Crafts, Weaving). Each product counts once for the root.
 */
@Service
public class CategoryTreeService {

    private final CategoryRepository categories;
    private final ProductRepository products;

    public CategoryTreeService(CategoryRepository categories, ProductRepository products) {
        this.categories = categories;
        this.products = products;
    }

    public record Node(String name, String slug, long productCount, List<Node> children) {
    }

    @Transactional(readOnly = true)
    public List<Node> tree() {
        List<Category> visible = categories.findByVisibleTrueOrderBySortOrderAscNameAsc();
        List<CategoryProductCount> counts = products.countByCategory(ProductStatus.ACTIVE);
        return visible.stream()
                .filter(category -> category.getParentId() == null)
                .map(root -> rootNode(root, childrenOf(root.getId(), visible), counts))
                .filter(node -> node.productCount() > 0)
                .toList();
    }

    private static List<Category> childrenOf(UUID parentId, List<Category> categories) {
        return categories.stream().filter(category -> parentId.equals(category.getParentId())).toList();
    }

    private static Node rootNode(Category root, List<Category> children, List<CategoryProductCount> counts) {
        long total = counts.stream()
                .filter(row -> CatalogNames.names(row.getCategory(), root)
                        || children.stream().anyMatch(child -> CatalogNames.names(row.getCategory(), child)))
                .mapToLong(CategoryProductCount::getTotal)
                .sum();
        List<Node> childNodes = children.stream()
                .map(child -> new Node(child.getName(), child.getSlug(), childCount(root, child, counts), List.of()))
                .filter(node -> node.productCount() > 0)
                .toList();
        return new Node(root.getName(), root.getSlug(), total, childNodes);
    }

    private static long childCount(Category root, Category child, List<CategoryProductCount> counts) {
        return counts.stream()
                .filter(row -> CatalogNames.names(row.getCategory(), root)
                        ? CatalogNames.names(row.getSubcategory(), child)
                        : CatalogNames.names(row.getCategory(), child))
                .mapToLong(CategoryProductCount::getTotal)
                .sum();
    }
}
