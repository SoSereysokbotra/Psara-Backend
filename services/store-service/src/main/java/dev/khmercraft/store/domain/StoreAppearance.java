package dev.khmercraft.store.domain;

/** The seller's storefront styling, with the field names and values of the legacy API. */
public record StoreAppearance(String style, String font, String brandColor, int shade) {
}
