package dev.khmercraft.store.migration;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Result of one migration run. {@code clean} is the only state in which store-service may take over:
 * nothing rejected, no photo lost and every total equal on both sides.
 */
record MigrationReport(
        Instant finishedAt,
        Map<String, Counts> collections,
        List<String> rejected,
        List<String> skippedMedia,
        List<Check> checks,
        boolean clean) {

    /** Documents of one legacy collection; {@code changed} of them differed from what was stored. */
    record Counts(int source, int imported, int changed) {
    }

    /** One total computed from the source documents and again from the store tables. */
    record Check(String name, long source, long target) {

        @JsonProperty
        boolean equal() {
            return source == target;
        }
    }
}
