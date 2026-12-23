package dev.khmercraft.payment.payway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.payment.config.PaywayProperties;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaywaySignerTest {

    private static final String TEST_KEY = "test-payway-secret-key";

    @Test
    void purchaseSignatureMatchesKnownVectorAndDependsOnFieldOrder() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("req_time", "20261206091522");
        fields.put("merchant_id", "ec_khmercraft");
        fields.put("tran_id", "KC1A2B3C4D5E6F");
        fields.put("amount", "42.00");
        fields.put("items", "W10=");
        fields.put("type", "purchase");
        fields.put("payment_option", "abapay_khqr_deeplink");
        fields.put("return_url", "aHR0cHM6Ly9hcGkua2htZXJjcmFmdC5jb20vY2FsbGJhY2s=");
        fields.put("currency", "USD");
        fields.put("lifetime", "30");

        String actual = PaywaySigner.signPurchase(fields, TEST_KEY);
        String expected = PaywaySigner.hmacSha512Base64(
                "20261206091522ec_khmercraftKC1A2B3C4D5E6F42.00W10=purchaseabapay_khqr_deeplink"
                        + "aHR0cHM6Ly9hcGkua2htZXJjcmFmdC5jb20vY2FsbGJhY2s=USD30",
                TEST_KEY);
        assertThat(actual).isEqualTo(expected);
        assertThat(PaywaySigner.verifyHmac(
                "20261206091522ec_khmercraftKC1A2B3C4D5E6F42.00W10=purchaseabapay_khqr_deeplink"
                        + "aHR0cHM6Ly9hcGkua2htZXJjcmFmdC5jb20vY2FsbGJhY2s=USD30",
                actual,
                TEST_KEY)).isTrue();

        // Swapping one field position in the concatenated input breaks verification.
        String tamperedOrder = "ec_khmercraft20261206091522KC1A2B3C4D5E6F42.00W10=purchaseabapay_khqr_deeplink"
                + "aHR0cHM6Ly9hcGkua2htZXJjcmFmdC5jb20vY2FsbGJhY2s=USD30";
        assertThat(PaywaySigner.verifyHmac(tamperedOrder, actual, TEST_KEY)).isFalse();
    }

    @Test
    void checkTransactionSignatureMatchesConcatenationAndPropertiesFailClosedWhenEnabledWithoutKeys() {
        String sig = PaywaySigner.signCheckTransaction("20261206091522", "ec_khmercraft", "KC123", TEST_KEY);
        assertThat(sig).isEqualTo(PaywaySigner.hmacSha512Base64("20261206091522ec_khmercraftKC123", TEST_KEY));

        assertThatThrownBy(() -> new PaywayProperties(
                true, "https://sandbox", "", "", "https://cb", "https://ok", "https://cancel"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void callbackPayloadFollowsTheAlphabeticalOrderOfTheKeys() throws IOException {
        Map<String, Object> body = new ObjectMapper().readValue("""
                {"tran_id":"KC1","status":"0","apv":123456,"return_params":null,"amount":10.50,"hash":"x"}""",
                new TypeReference<>() { });

        assertThat(PaywaySigner.callbackPayload(body)).isEqualTo("10.5" + "123456" + "0" + "KC1");
    }
}
