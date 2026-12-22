package dev.khmercraft.support.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SupportEventsTest {

    @Test
    void aShortMessageIsItsOwnPreview() {
        assertThat(SupportEvents.preview("Thanks!")).isEqualTo("Thanks!");
        assertThat(SupportEvents.preview("x".repeat(SupportEvents.PREVIEW_LENGTH))).hasSize(SupportEvents.PREVIEW_LENGTH);
    }

    @Test
    void aLongMessageIsCutWithoutSplittingACharacter() {
        String khmer = "សួស្តី".repeat(40);
        String preview = SupportEvents.preview(khmer);
        assertThat(preview.codePointCount(0, preview.length())).isEqualTo(SupportEvents.PREVIEW_LENGTH);
        assertThat(preview).endsWith("…");
        String emoji = "😀".repeat(200);
        String cut = SupportEvents.preview(emoji);
        assertThat(cut.codePointCount(0, cut.length())).isEqualTo(SupportEvents.PREVIEW_LENGTH);
        assertThat(cut).startsWith("😀".repeat(SupportEvents.PREVIEW_LENGTH - 1)).hasSize((SupportEvents.PREVIEW_LENGTH - 1) * 2 + 1);
    }
}
