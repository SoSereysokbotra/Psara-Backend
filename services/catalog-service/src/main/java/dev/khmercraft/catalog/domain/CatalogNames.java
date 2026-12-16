package dev.khmercraft.catalog.domain;

import java.util.Locale;

/**
 * Matches a stored display name against a request value that is either the name itself or its slug
 * (BR-41): each hyphen of the slug stands for any run of characters other than {@code a-z0-9}.
 */
public final class CatalogNames {

    /** Same character class on the SQL side, see {@code CatalogSearchService}. */
    public static final String SEPARATOR_PATTERN = "[^a-z0-9]+";

    private CatalogNames() {
    }

    /** The slug form of a name; empty when it has no Latin letter or digit, e.g. a Khmer name. */
    public static String slugOf(String name) {
        return name.toLowerCase(Locale.ROOT)
                .replaceAll(SEPARATOR_PATTERN, "-")
                .replaceAll("^-|-$", "");
    }

    /** Whether the stored product value names this category. */
    public static boolean names(String stored, Category category) {
        if (stored == null) {
            return false;
        }
        String slug = slugOf(stored);
        return stored.equalsIgnoreCase(category.getName()) || (!slug.isEmpty() && slug.equals(category.getSlug()));
    }
}
