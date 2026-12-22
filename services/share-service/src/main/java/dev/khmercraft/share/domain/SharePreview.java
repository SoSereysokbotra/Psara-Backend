package dev.khmercraft.share.domain;

import java.math.BigDecimal;

/**
 * Everything a link preview shows, built only from what catalog and store hold: nothing from the request reaches the
 * text, so a share link cannot be crafted to show a misleading title under our domain.
 *
 * @param canonicalUrl the share link itself (what {@code og:url} names)
 * @param targetUrl where a person lands: the website plus validated ids, never request text
 * @param price set for a product only
 */
public record SharePreview(Kind kind, String title, String description, String imageUrl, String canonicalUrl,
        String targetUrl, BigDecimal price) {

    public enum Kind { PRODUCT, STORE }
}
