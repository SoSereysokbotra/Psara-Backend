package dev.khmercraft.order.repo;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public interface CustomerAggregate {

    UUID getBuyerId();

    String getBuyerName();

    String getBuyerPhone();

    long getOrderCount();

    BigDecimal getTotalSpent();

    Instant getLastOrderAt();
}
