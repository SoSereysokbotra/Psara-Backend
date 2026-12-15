package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

/**
 * With no OAuth credentials configured, the documented contract is {@code 503
 * OAUTH_NOT_CONFIGURED} on both start endpoints (spec §8.4, §20.1) — not a redirect and not a
 * startup failure.
 */
@TestPropertySource(properties = {
    "khmercraft.oauth.google.client-id=",
    "khmercraft.oauth.google.client-secret=",
    "khmercraft.oauth.google.redirect-uri=",
    "khmercraft.oauth.telegram.client-id=",
    "khmercraft.oauth.telegram.redirect-uri="
})
class OAuthNotConfiguredIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Test
    void googleStartReturns503() {
        ResponseEntity<Map> response = http.getForEntity("/auth/google", Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(errorCode(response)).isEqualTo("OAUTH_NOT_CONFIGURED");
    }

    @Test
    void telegramStartReturns503() {
        ResponseEntity<Map> response = http.getForEntity("/auth/telegram", Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(errorCode(response)).isEqualTo("OAUTH_NOT_CONFIGURED");
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }
}
