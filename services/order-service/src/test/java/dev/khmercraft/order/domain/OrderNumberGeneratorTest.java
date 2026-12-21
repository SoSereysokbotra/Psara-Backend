package dev.khmercraft.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class OrderNumberGeneratorTest {

    private static final Pattern PATTERN = Pattern.compile("^KC-\\d{6}-[0-9A-Z]{6}$");

    @Test
    void generatesUtcDateAndSixBase36UppercaseChars() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-17T23:30:00Z"), ZoneOffset.UTC);
        OrderNumberGenerator generator = new OrderNumberGenerator(clock);

        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 500; i++) {
            String number = generator.nextMarketplaceNumber();
            assertThat(number).matches(PATTERN);
            assertThat(number).startsWith("KC-261217-");
            seen.add(number);
        }
        assertThat(seen).hasSize(500);
    }
}
