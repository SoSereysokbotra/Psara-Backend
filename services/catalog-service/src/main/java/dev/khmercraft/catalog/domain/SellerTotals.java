package dev.khmercraft.catalog.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** One seller with the totals of their published products. */
public interface SellerTotals {

    UUID getSellerUserId();

    String getSellerName();

    String getStoreName();

    String getLocation();

    long getProductCount();

    BigDecimal getRating();

    long getReviewCount();

    long getSoldCount();
}
