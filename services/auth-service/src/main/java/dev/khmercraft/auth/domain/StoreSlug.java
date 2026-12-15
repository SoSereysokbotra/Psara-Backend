package dev.khmercraft.auth.domain;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * BR-45 slug of a requested store name: lower-case, every non-alphanumeric run becomes one hyphen,
 * trimmed. Uniqueness belongs to store-service, which owns the table and adds the collision suffix.
 */
public final class StoreSlug {

    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");
    private static final Pattern EDGE_HYPHENS = Pattern.compile("^-|-$");
    private static final int ID_SUFFIX_LENGTH = 8;

    private StoreSlug() {
    }

    /** A name without Latin letters or digits (Khmer script) has no BR-45 slug, so the id supplies one. */
    public static String of(String storeName, UUID storeId) {
        String hyphenated = NON_ALPHANUMERIC.matcher(storeName.toLowerCase(Locale.ROOT)).replaceAll("-");
        String slug = EDGE_HYPHENS.matcher(hyphenated).replaceAll("");
        if (!slug.isEmpty()) {
            return slug;
        }
        String id = storeId.toString();
        return "store-" + id.substring(id.length() - ID_SUFFIX_LENGTH);
    }
}
