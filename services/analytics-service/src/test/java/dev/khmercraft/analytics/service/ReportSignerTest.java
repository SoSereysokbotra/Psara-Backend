package dev.khmercraft.analytics.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import dev.khmercraft.analytics.service.ReportSigner.SignedLink;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReportSignerTest {

    private static final String SECRET = "a-report-url-secret-of-at-least-32-bytes";
    private static final Instant NOW = Instant.parse("2026-12-25T03:00:00Z");
    private static final UUID JOB = UUID.fromString("018f0000-0000-7000-8000-000000000001");

    @Test
    void aLinkIsValidForItsJobUntilItExpires() {
        ReportSigner signer = signer(NOW);
        SignedLink link = signer.link("/r", JOB);
        long expires = NOW.plus(Duration.ofMinutes(15)).getEpochSecond();
        String signature = link.path().substring(link.path().indexOf("signature=") + "signature=".length());

        assertThat(link.path()).startsWith("/r/" + JOB + "/download?expires=" + expires + "&signature=");
        assertThat(link.expiresAt()).isEqualTo(Instant.ofEpochSecond(expires));
        assertThat(signer.valid(JOB, expires, signature)).isTrue();
        assertThat(signer(NOW.plus(Duration.ofMinutes(15))).valid(JOB, expires, signature)).as("last second").isTrue();
        assertThat(signer(NOW.plus(Duration.ofMinutes(16))).valid(JOB, expires, signature)).isFalse();
        assertThat(signer.valid(UUID.randomUUID(), expires, signature)).isFalse();
        assertThat(signer.valid(JOB, expires + 60, signature)).isFalse();
        assertThat(signer.valid(JOB, expires, signature + "x")).isFalse();
        assertThat(signer.valid(JOB, null, signature)).isFalse();
        assertThat(signer.valid(JOB, expires, null)).isFalse();
    }

    @Test
    void aShortOrMissingSecretFailsStartup() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        assertThatIllegalStateException().isThrownBy(() -> new ReportSigner("short", Duration.ofMinutes(15), clock));
        assertThatIllegalStateException().isThrownBy(() -> new ReportSigner(null, Duration.ofMinutes(15), clock));
    }

    private static ReportSigner signer(Instant now) {
        return new ReportSigner(SECRET, Duration.ofMinutes(15), Clock.fixed(now, ZoneOffset.UTC));
    }
}
