package dev.khmercraft.share.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;

class ShareLinksTest {

    @Test
    void trailingSlashesAreDropped() {
        ShareLinks links = new ShareLinks("https://psara.example//", "http://api.psara.example:8080/");
        assertThat(links.web()).isEqualTo("https://psara.example");
        assertThat(links.api()).isEqualTo("http://api.psara.example:8080");
    }

    @Test
    void aMissingOrRelativeUrlFailsStartup() {
        assertThatIllegalStateException().isThrownBy(() -> ShareLinks.base("WEB_URL", null)).withMessageContaining("WEB_URL");
        assertThatIllegalStateException().isThrownBy(() -> ShareLinks.base("WEB_URL", " "));
        assertThatIllegalStateException().isThrownBy(() -> ShareLinks.base("WEB_URL", "/relative"));
        assertThatIllegalStateException().isThrownBy(() -> ShareLinks.base("WEB_URL", "ftp://host"));
        assertThatIllegalStateException().isThrownBy(() -> ShareLinks.base("WEB_URL", "http://bad host"));
    }
}
