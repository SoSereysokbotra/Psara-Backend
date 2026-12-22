package dev.khmercraft.payout.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AccountMaskTest {

    @Test
    @DisplayName("PAYOUT-11: only the last four digits are shown")
    void masksAllButLastFour() {
        assertThat(AccountMask.mask("000 123 456 789")).isEqualTo("•••• 6789");
        assertThat(AccountMask.mask("12-34-5678")).isEqualTo("•••• 5678");
        assertThat(AccountMask.mask("1234")).isEqualTo("1234");
        assertThat(AccountMask.mask(null)).isNull();
    }
}
