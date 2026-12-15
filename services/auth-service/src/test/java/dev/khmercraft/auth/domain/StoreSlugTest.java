package dev.khmercraft.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** BR-45 slug rule for the store a seller registers with. */
class StoreSlugTest {

    private static final UUID ID = UUID.fromString("01900000-0000-7000-8000-00001a2b3c4d");

    @Test
    void lowerCasesAndCollapsesNonAlphanumericRuns() {
        assertThat(StoreSlug.of("Angkor Silk Studio", ID)).isEqualTo("angkor-silk-studio");
        assertThat(StoreSlug.of("  Krama & Co. -- No.7! ", ID)).isEqualTo("krama-co-no-7");
    }

    @Test
    void aKhmerOnlyNameFallsBackToTheStoreId() {
        assertThat(StoreSlug.of("ហាងសូត្រអង្គរ", ID)).isEqualTo("store-1a2b3c4d");
        assertThat(StoreSlug.of("ហាង Angkor", ID)).isEqualTo("angkor");
    }
}
