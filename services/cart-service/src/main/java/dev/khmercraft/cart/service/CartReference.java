package dev.khmercraft.cart.service;

import java.util.UUID;

/** Cached cart state only; catalog prices and product details are never cached. */
public record CartReference(UUID id, UUID productId, int quantity) {
}
