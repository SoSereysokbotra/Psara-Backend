package dev.khmercraft.share.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextsTest {

    @Test
    void clipFlattensWhitespaceAndEndsWithAnEllipsis() {
        assertThat(Texts.clip("  a\n\tb  ", 10)).isEqualTo("a b");
        assertThat(Texts.clip("abcdefghij", 10)).isEqualTo("abcdefghij");
        assertThat(Texts.clip("abcd efghijk", 6)).isEqualTo("abcd…");
    }

    @Test
    void queryTextIsCutAndBlankIsAbsent() {
        assertThat(Texts.clipRaw(null, 3)).isNull();
        assertThat(Texts.clipRaw("  ", 3)).isNull();
        assertThat(Texts.clipRaw("abcdef", 3)).isEqualTo("abc");
        assertThat(Texts.clipRaw("ab", 3)).isEqualTo("ab");
    }

    @Test
    void firstPresentPrefersTheFirst() {
        assertThat(Texts.firstPresent(" Store ", "Seller")).isEqualTo("Store");
        assertThat(Texts.firstPresent(" ", "Seller")).isEqualTo("Seller");
        assertThat(Texts.firstPresent(null, null)).isNull();
    }
}
