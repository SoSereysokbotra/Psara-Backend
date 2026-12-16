package dev.khmercraft.catalog.repo;

/** Number of products per distinct category and subcategory text. */
public interface CategoryProductCount {

    String getCategory();

    String getSubcategory();

    long getTotal();
}
