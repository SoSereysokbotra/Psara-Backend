package dev.khmercraft.gateway.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class DeprecationPropertiesTest {

    private static final Instant DEPRECATED = Instant.parse("2027-01-01T00:00:00Z");
    private static final Instant SUNSET = Instant.parse("2027-07-01T00:00:00Z");

    @Test
    void offNeedsNoDates() {
        assertThatCode(() -> new DeprecationProperties(false, null, null)).doesNotThrowAnyException();
    }

    @Test
    void onNeedsBothDates() {
        assertThatIllegalStateException().isThrownBy(() -> new DeprecationProperties(true, DEPRECATED, null))
                .withMessageContaining("sunset");
        assertThatIllegalStateException().isThrownBy(() -> new DeprecationProperties(true, null, SUNSET))
                .withMessageContaining("deprecated-at");
    }

    @Test
    void theSunsetComesAfterTheDeprecation() {
        assertThatIllegalStateException().isThrownBy(() -> new DeprecationProperties(true, SUNSET, DEPRECATED))
                .withMessageContaining("after");
        assertThatCode(() -> new DeprecationProperties(true, DEPRECATED, SUNSET)).doesNotThrowAnyException();
    }
}
