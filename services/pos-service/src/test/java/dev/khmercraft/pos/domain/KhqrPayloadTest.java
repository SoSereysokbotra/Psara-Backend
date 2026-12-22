package dev.khmercraft.pos.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class KhqrPayloadTest {

    @Test
    void crcIsCcittFalse() {
        assertThat(KhqrPayload.crc16("123456789")).isEqualTo("29B1");
    }

    @Test
    void anIndividualKhqrCarriesTheAccountAmountAndBillAndEndsInItsOwnCrc() {
        String qr = KhqrPayload.build(new KhqrPayload.Request("sokdara@aba", "Sokdara Silk", "Siem Reap",
                new BigDecimal("12.50"), "KC-POS-261225-ABC123", "Main Register"), 1_767_000_000_000L);

        assertThat(qr).startsWith("000201" + "010212" + "2915" + "0011sokdara@aba" + "52045999" + "5303840");
        assertThat(qr).contains("54" + "04" + "12.5").contains("5802KH").contains("5912Sokdara Silk")
                .contains("6009Siem Reap").contains("0120KC-POS-261225-ABC123").contains("0313Main Register")
                .contains("99170013" + "1767000000000");
        String body = qr.substring(0, qr.length() - 4);
        assertThat(body).endsWith("6304");
        assertThat(qr.substring(qr.length() - 4)).isEqualTo(KhqrPayload.crc16(body));
    }

    @Test
    void namesAreAsciiAndClampedAndMissingPartsFallBack() {
        String qr = KhqrPayload.build(new KhqrPayload.Request("seller.one@acleda", "ហាងសូត្រ", null,
                new BigDecimal("3"), null, null), 1L);

        assertThat(qr).contains("5912Psara Seller").contains("6010Phnom Penh").contains("54013").doesNotContain("6203");
        assertThat(KhqrPayload.amount(new BigDecimal("10.00"))).isEqualTo("10");
        assertThat(KhqrPayload.amount(new BigDecimal("0.105"))).isEqualTo("0.11");

        String clamped = KhqrPayload.build(new KhqrPayload.Request("a@aba", "Café Ángkor Handmade Weavers Co", "Kampong Chhnang Province",
                BigDecimal.ONE, null, null), 1L);
        assertThat(clamped).contains("5925Cafe Angkor Handmade Weav").contains("6015Kampong Chhnang");
    }

    @Test
    void anInvalidAccountIsRefused() {
        assertThatThrownBy(() -> KhqrPayload.build(new KhqrPayload.Request("not an account", "Shop", null,
                BigDecimal.ONE, null, null), 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> KhqrPayload.build(new KhqrPayload.Request(null, "Shop", null,
                BigDecimal.ONE, null, null), 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(KhqrPayload.BAKONG_ACCOUNT.matcher("Shop_1@ABA").matches()).isTrue();
    }
}
