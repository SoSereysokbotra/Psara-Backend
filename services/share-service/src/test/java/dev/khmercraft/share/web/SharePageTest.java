package dev.khmercraft.share.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.share.domain.SharePreview;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class SharePageTest {

    @Test
    void aProductPageCarriesItsTagsAndSendsThePersonOn() {
        String html = SharePage.preview(new SharePreview(SharePreview.Kind.PRODUCT, "Clay mug", "$12.50 · Angkor — Mug",
                "https://api/p/1/image", "https://api/share/product/1", "https://web/product/1", new BigDecimal("12.5")));

        assertThat(html).startsWith("<!doctype html>")
                .contains("<title>Clay mug | Psara</title>")
                .contains("<meta property=\"og:type\" content=\"product\">")
                .contains("<meta property=\"og:image\" content=\"https://api/p/1/image\">")
                .contains("<meta property=\"og:image:alt\" content=\"Clay mug\">")
                .contains("<meta property=\"product:price:amount\" content=\"12.50\">")
                .contains("<meta property=\"product:price:currency\" content=\"USD\">")
                .contains("<meta name=\"twitter:card\" content=\"summary_large_image\">")
                .contains("<meta http-equiv=\"refresh\" content=\"0;url=https://web/product/1\">")
                .contains("<link rel=\"canonical\" href=\"https://web/product/1\">")
                .doesNotContain("<script");
    }

    @Test
    void aStorePageWithoutPhotoOrPriceLeavesThoseTagsOut() {
        String html = SharePage.preview(new SharePreview(SharePreview.Kind.STORE, "Angkor", "", null,
                "https://api/share/store/1", "https://web/stores/1", null));

        assertThat(html).contains("<meta property=\"og:type\" content=\"website\">")
                .contains("<meta name=\"twitter:card\" content=\"summary\">")
                .doesNotContain("og:image").doesNotContain("product:price").doesNotContain("og:description")
                .doesNotContain("twitter:image");
    }

    @Test
    void everyValueIsEscaped() {
        String html = SharePage.preview(new SharePreview(SharePreview.Kind.PRODUCT, "<script>alert('x')</script> & \"q\"",
                "a<b", null, "https://api/x", "https://web/x?a=1&b=2", BigDecimal.ONE));

        assertThat(html).doesNotContain("<script>")
                .contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;q&quot;")
                .contains("content=\"a&lt;b\"")
                .contains("url=https://web/x?a=1&amp;b=2");
        assertThat(SharePage.escape(null)).isEmpty();
    }

    @Test
    void theUnavailableAndBusyPagesNameNothing() {
        assertThat(SharePage.unavailable("https://web")).contains("This link is no longer available")
                .contains("<meta name=\"robots\" content=\"noindex\">").contains("href=\"https://web\"")
                .doesNotContain("og:");
        assertThat(SharePage.busy("https://web")).contains("cannot be shown right now").doesNotContain("og:");
    }
}
