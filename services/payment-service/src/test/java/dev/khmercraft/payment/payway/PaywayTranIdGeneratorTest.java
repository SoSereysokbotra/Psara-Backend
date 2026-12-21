package dev.khmercraft.payment.payway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PaywayTranIdGeneratorTest {

    @Test
    void generatesUppercaseAtMostTwentyCharactersAndUnique() {
        PaywayTranIdGenerator generator = new PaywayTranIdGenerator(
                Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC));
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            String id = generator.nextTranId();
            assertThat(id).matches("^KC[A-Z0-9]{1,18}$");
            assertThat(id.length()).isLessThanOrEqualTo(20);
            assertThat(seen.add(id)).isTrue();
        }
    }
}
