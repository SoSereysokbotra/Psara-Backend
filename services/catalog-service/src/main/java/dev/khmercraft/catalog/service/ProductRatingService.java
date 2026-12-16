package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.repo.ProductRepository;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stores the rating aggregate that review-service computes; it is never incremented here (BR-36). */
@Service
public class ProductRatingService {

    private final ProductRepository products;

    public ProductRatingService(ProductRepository products) {
        this.products = products;
    }

    /** @return whether the product exists */
    @Transactional
    public boolean apply(UUID productId, BigDecimal rating, int reviewCount) {
        return products.updateRating(productId, rating, reviewCount) > 0;
    }
}
