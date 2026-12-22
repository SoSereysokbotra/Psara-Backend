package dev.khmercraft.analytics.domain;

import java.time.LocalDate;
import java.util.UUID;

/** One {@code daily_rollups} key: a store and a market day. */
public record StoreDay(UUID storeId, LocalDate day) {
}
