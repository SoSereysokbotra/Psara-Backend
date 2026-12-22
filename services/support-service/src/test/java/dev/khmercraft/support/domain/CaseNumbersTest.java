package dev.khmercraft.support.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CaseNumbersTest {

    private static CaseNumbers at(String instant) {
        return new CaseNumbers(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("STORE-13: the legacy format CASE-YYYY-NNNN")
    void legacyFormat() {
        CaseNumbers numbers = at("2026-06-15T05:00:00Z");
        assertThat(numbers.format(1)).isEqualTo("CASE-2026-0001");
        assertThat(numbers.format(42)).isEqualTo("CASE-2026-0042");
        assertThat(numbers.format(9999)).isEqualTo("CASE-2026-9999");
        assertThat(numbers.format(12345)).as("a fifth digit is added, as padStart did").isEqualTo("CASE-2026-12345");
    }

    @Test
    void theYearIsPhnomPenhs() {
        assertThat(at("2026-12-31T16:59:59Z").format(7)).as("23:59 on 31 Dec in Phnom Penh").isEqualTo("CASE-2026-0007");
        assertThat(at("2026-12-31T17:00:00Z").format(8)).as("00:00 on 1 Jan in Phnom Penh").isEqualTo("CASE-2027-0008");
    }

    @Test
    void theSequenceIsPositive() {
        assertThatThrownBy(() -> at("2026-06-15T05:00:00Z").format(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
        "CASE-2025-0001, 1", "CASE-2026-0420, 420", "CASE-2026-12345, 12345", "CASE-2026-0007-abc123, -1", "case-2026-0001, -1",
        "KC-2026-0001, -1", "null, -1",
    })
    void theNumberOfALegacyCaseNumber(String caseNumber, long expected) {
        assertThat(CaseNumbers.sequenceOf(caseNumber)).isEqualTo(expected);
    }
}
