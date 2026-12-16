package dev.khmercraft.catalog.migration;

import java.time.Instant;
import java.util.List;

/**
 * Result of one migration run. {@code clean} is the only state in which the catalog may take over:
 * nothing rejected, no photo lost and every total equal on both sides.
 */
record MigrationReport(
        Instant finishedAt,
        int sourceProducts,
        int importedProducts,
        int changedProducts,
        int changedCategories,
        List<String> rejectedProducts,
        List<String> skippedMedia,
        List<Check> checks,
        boolean clean) {

    /** One total computed from the source documents and again from the catalog tables. */
    record Check(String name, String source, String target, boolean equal) {
    }
}
