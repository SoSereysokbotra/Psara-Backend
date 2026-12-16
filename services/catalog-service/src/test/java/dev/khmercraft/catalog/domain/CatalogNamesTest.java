package dev.khmercraft.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.common.domain.MediaUrl;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CatalogNamesTest {

    @ParameterizedTest
    @CsvSource({
        "Bowls & Plates,bowls-plates", "Weaving,weaving", "Bags (hand-made),bags-hand-made", "ក្រមា,''", "  Silk  ,silk"
    })
    void slugReplacesEveryRunOfOtherCharactersByOneHyphen(String name, String slug) {
        assertThat(CatalogNames.slugOf(name)).isEqualTo(slug);
    }

    @Test
    void aStoredValueNamesACategoryByNameOrSlug() {
        Category plates = new Category(UUID.randomUUID(), null, "bowls-plates", "Bowls & Plates", 1, true);
        assertThat(CatalogNames.names("bowls & plates", plates)).isTrue();
        assertThat(CatalogNames.names("Bowls / Plates", plates)).isTrue();
        assertThat(CatalogNames.names("Bowls", plates)).isFalse();
        assertThat(CatalogNames.names(null, plates)).isFalse();

        Category khmer = new Category(UUID.randomUUID(), null, "krama", "ក្រមា", 1, true);
        assertThat(CatalogNames.names("ក្រមា", khmer)).isTrue();
        assertThat(CatalogNames.names("សូត្រ", khmer)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://cdn.khmercraft.dev/a.webp", "http://localhost:9000/a.webp", "/media/a.webp"})
    void webAddressesArePublic(String url) {
        assertThat(MediaUrl.publicOrNull(url)).isEqualTo(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "data:image/png;base64,AAAA", "DATA:image/png;base64,AAAA", "file:///tmp/a.webp", "javascript:alert(1)",
        "//evil.example/a.webp", "a.webp", "https://", "not a url", ""
    })
    void anythingElseIsNoImage(String value) {
        assertThat(MediaUrl.publicOrNull(value)).isNull();
        assertThat(MediaUrl.publicOrNull(null)).isNull();
    }

    @Test
    void onlyUnderFiveCapsThePrice() {
        BigDecimal five = new BigDecimal("5");
        assertThat(ProductCollection.UNDER_5.capPrice(null)).isEqualTo(five);
        assertThat(ProductCollection.UNDER_5.capPrice(BigDecimal.TEN)).isEqualTo(five);
        assertThat(ProductCollection.UNDER_5.capPrice(BigDecimal.ONE)).isEqualTo(BigDecimal.ONE);
        assertThat(ProductCollection.TOP_PICKS.capPrice(BigDecimal.TEN)).isEqualTo(BigDecimal.TEN);
        assertThat(ProductCollection.TOP_PICKS.capPrice(null)).isNull();
    }
}
