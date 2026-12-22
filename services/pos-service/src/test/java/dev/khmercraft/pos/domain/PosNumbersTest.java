package dev.khmercraft.pos.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PosNumbersTest {

    // 23:30 in Phnom Penh is still the 25th in UTC: numbers use the UTC date, like marketplace orders.
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-25T16:30:00Z"), ZoneOffset.UTC);

    @Test
    void saleAndRefundNumbersCarryTheirPrefixTheUtcDateAndSixBase36Characters() {
        PosNumbers numbers = new PosNumbers(clock, new Random(7));

        assertThat(numbers.nextSaleNumber()).matches("^KC-POS-261225-[0-9A-Z]{6}$");
        assertThat(numbers.nextRefundNumber()).matches("^KC-RF-261225-[0-9A-Z]{6}$");
        assertThat(new PosNumbers(clock).nextSaleNumber()).startsWith(PosNumbers.SALE_PREFIX);
    }

    @Test
    void theSameRandomSequenceGivesTheSameNumbers() {
        assertThat(new PosNumbers(clock, new Random(1)).nextSaleNumber())
                .isEqualTo(new PosNumbers(clock, new Random(1)).nextSaleNumber());
    }
}
