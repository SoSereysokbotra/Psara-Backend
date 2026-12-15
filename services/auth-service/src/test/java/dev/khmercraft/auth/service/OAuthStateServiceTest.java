package dev.khmercraft.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.khmercraft.auth.config.JwtSigningProperties;
import dev.khmercraft.auth.config.OAuthProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Signed OAuth state (spec §8.4): tamper, expiry, provider binding and open-redirect defence. */
class OAuthStateServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final JwtSigningProperties SIGNING =
            new JwtSigningProperties("test-signing-key", Duration.ofMinutes(15), Duration.ofDays(7));
    private static final OAuthProperties PROPERTIES =
            new OAuthProperties(null, null, Duration.ofMinutes(10));

    @Test
    void roundTripsTheProviderAndReturnUrl() {
        OAuthStateService service = serviceAt(NOW);

        String state = service.issue("GOOGLE", "/checkout?step=2");

        assertThat(service.verify(state, "GOOGLE")).isEqualTo("/checkout?step=2");
    }

    @Test
    void rejectsATamperedState() {
        OAuthStateService service = serviceAt(NOW);
        String state = service.issue("GOOGLE", "/checkout");
        char last = state.charAt(state.length() - 1);
        // 'E', not 'B': the last character has two unused bits, so 'A' and 'B' decode to the same bytes.
        String tampered = state.substring(0, state.length() - 1) + (last == 'A' ? 'E' : 'A');

        assertThatThrownBy(() -> service.verify(tampered, "GOOGLE"))
                .isInstanceOf(OAuthFailure.class);
    }

    @Test
    void rejectsAStateIssuedForAnotherProvider() {
        OAuthStateService service = serviceAt(NOW);

        String state = service.issue("GOOGLE", "/checkout");

        assertThatThrownBy(() -> service.verify(state, "TELEGRAM"))
                .isInstanceOf(OAuthFailure.class);
    }

    @Test
    void rejectsAnExpiredState() {
        String state = serviceAt(NOW).issue("GOOGLE", "/checkout");

        assertThatThrownBy(() -> serviceAt(NOW.plus(Duration.ofMinutes(10))).verify(state, "GOOGLE"))
                .isInstanceOf(OAuthFailure.class);
    }

    @Test
    void rejectsMissingOrMalformedState() {
        OAuthStateService service = serviceAt(NOW);

        assertThatThrownBy(() -> service.verify(null, "GOOGLE")).isInstanceOf(OAuthFailure.class);
        assertThatThrownBy(() -> service.verify("not-a-state", "GOOGLE")).isInstanceOf(OAuthFailure.class);
    }

    @Test
    void unsafeReturnUrlsFallBackToTheSiteRoot() {
        assertThat(OAuthStateService.safeReturnUrl(null)).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("")).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("https://evil.example")).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("//evil.example")).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("/\\evil.example")).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("/ok\\evil.example")).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("/path\r\nSet-Cookie: x=1")).isEqualTo("/");
        assertThat(OAuthStateService.safeReturnUrl("/checkout")).isEqualTo("/checkout");
    }

    private static OAuthStateService serviceAt(Instant instant) {
        Clock clock = Clock.fixed(instant, ZoneOffset.UTC);
        return new OAuthStateService(SIGNING, PROPERTIES, clock);
    }
}
