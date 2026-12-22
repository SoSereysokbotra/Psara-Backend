package dev.khmercraft.share.service;

import dev.khmercraft.share.client.CatalogClient;
import dev.khmercraft.share.client.CatalogClient.Product;
import dev.khmercraft.share.client.CatalogClient.ProductPage;
import dev.khmercraft.share.client.StoreClient;
import dev.khmercraft.share.client.StoreClient.Store;
import dev.khmercraft.share.config.ShareLinks;
import dev.khmercraft.share.domain.SharePreview;
import dev.khmercraft.share.domain.Texts;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * The legacy share rules (P12-T11, legacy {@code share.service.ts}): only a live product or an open store has a
 * preview; anything else is empty, and the caller answers one generic page for every "no".
 */
@Service
public class SharePreviews {

    static final int MAX_QUERY_TEXT = 80;
    static final int MAX_STORE_KEY = 120;
    // TODO(decision): Q-122 — a store key is an id or slug of letters, digits, marks, '-' or '_'; anything else is
    // treated as missing without asking store-service.
    private static final Pattern STORE_KEY = Pattern.compile("[\\p{L}\\p{N}\\p{M}_-]{1,120}");
    private static final String NO_DESCRIPTION = "Handmade in Cambodia.";

    private final CatalogClient catalog;
    private final StoreClient stores;
    private final ShareLinks links;

    public SharePreviews(CatalogClient catalog, StoreClient stores, ShareLinks links) {
        this.catalog = catalog;
        this.stores = stores;
        this.links = links;
    }

    /** A published product, by id only (as legacy: a slug or a malformed id has no preview). */
    public Optional<SharePreview> product(String id) {
        Optional<UUID> productId = uuid(id);
        if (productId.isEmpty()) {
            return Optional.empty();
        }
        return catalog.product(productId.get()).map(this::productPreview);
    }

    private SharePreview productPreview(Product product) {
        String seller = Texts.firstPresent(product.storeName(), product.sellerName());
        String price = "$" + product.price().setScale(2, RoundingMode.HALF_UP).toPlainString();
        String about = Texts.isBlank(product.description()) ? NO_DESCRIPTION : Texts.clip(product.description(), 160);
        String description = seller == null ? price + " — " + about : price + " · " + seller + " — " + about;
        return new SharePreview(SharePreview.Kind.PRODUCT, product.name(), description,
                product.hasImage() ? photo(product.id()) : null,
                links.api() + "/api/share/product/" + product.id(),
                links.web() + "/product/" + product.id(),
                product.price());
    }

    /**
     * An open store, or one category of it. The category and sub-category count only when the store really sells
     * them; anything else is ignored, which keeps arbitrary text out of the preview and the redirect.
     */
    public Optional<SharePreview> store(String idOrSlug, String category, String subcategory) {
        if (idOrSlug == null || !STORE_KEY.matcher(idOrSlug).matches()) {
            return Optional.empty();
        }
        Optional<Store> found = stores.store(idOrSlug);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Store store = found.get();
        String wantedCategory = Texts.clipRaw(category, MAX_QUERY_TEXT);
        String wantedSub = Texts.clipRaw(subcategory, MAX_QUERY_TEXT);

        Scope scope = scope(store.id(), wantedCategory, wantedSub);
        String label = scope.sub() != null ? scope.sub() : scope.category();
        long count = scope.page().total();
        String counted = count + " product" + (count == 1 ? "" : "s");
        String blurb = !Texts.isBlank(store.tagline()) ? store.tagline().trim()
                : Texts.isBlank(store.description()) ? "" : Texts.clip(store.description(), 140);
        String query = query(scope);
        UUID cover = scope.page().products().stream().filter(Product::hasImage).map(Product::id).findFirst()
                .orElse(null);
        return Optional.of(new SharePreview(SharePreview.Kind.STORE,
                label == null ? store.name() : label + " at " + store.name(),
                blurb.isEmpty() ? counted + " from " + store.name() + " on Psara." : counted + " · " + blurb,
                cover == null ? null : photo(cover),
                links.api() + "/api/share/store/" + store.id() + query,
                links.web() + "/stores/" + store.id() + query,
                null));
    }

    private record Scope(String category, String sub, ProductPage page) {
    }

    // TODO(decision): Q-122 — the category is matched by catalog's own filter (name or slug, case ignored) and named
    // as the matching product spells it; the cover is the newest product with a photo among the first 60.
    private Scope scope(UUID storeId, String category, String sub) {
        if (category != null && sub != null) {
            ProductPage both = catalog.storeProducts(storeId, category, sub);
            if (both.total() > 0 && !both.products().isEmpty()) {
                Product first = both.products().get(0);
                return new Scope(first.category(), first.subcategory(), both);
            }
        }
        if (category != null) {
            ProductPage inCategory = catalog.storeProducts(storeId, category, null);
            if (inCategory.total() > 0 && !inCategory.products().isEmpty()) {
                return new Scope(inCategory.products().get(0).category(), null, inCategory);
            }
        }
        return new Scope(null, null, catalog.storeProducts(storeId, null, null));
    }

    private static String query(Scope scope) {
        StringBuilder query = new StringBuilder();
        if (scope.category() != null) {
            query.append("?category=").append(URLEncoder.encode(scope.category(), StandardCharsets.UTF_8));
            if (scope.sub() != null) {
                query.append("&sub=").append(URLEncoder.encode(scope.sub(), StandardCharsets.UTF_8));
            }
        }
        return query.toString();
    }

    private String photo(UUID productId) {
        return links.api() + "/api/products/" + productId + "/image";
    }

    private static Optional<UUID> uuid(String value) {
        if (value == null || value.length() != 36) {
            return Optional.empty();
        }
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equals(value.toLowerCase(Locale.ROOT)) ? Optional.of(parsed) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
