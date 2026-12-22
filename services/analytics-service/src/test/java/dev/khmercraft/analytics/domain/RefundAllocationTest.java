package dev.khmercraft.analytics.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RefundAllocationTest {

    @Test
    void spreadsInProportionAndTheLastLineTakesTheRemainder() {
        assertThat(allocate("10", "10", "20")).containsExactly("3.33", "6.67");
        assertThat(allocate("1", "1", "1", "1")).containsExactly("0.33", "0.33", "0.34");
    }

    @Test
    void isCappedAtTheLinesTotal() {
        assertThat(allocate("100", "10", "20")).containsExactly("10.00", "20.00");
    }

    @Test
    void nothingRefundedGivesZeros() {
        assertThat(allocate(null, "10", "20")).containsExactly("0.00", "0.00");
        assertThat(allocate("0", "10")).containsExactly("0.00");
        assertThat(allocate("-5", "10")).containsExactly("0.00");
        assertThat(allocate("5", "0", "0")).as("no gross to refund").containsExactly("0.00", "0.00");
        assertThat(allocate("5")).isEmpty();
    }

    @Test
    void aLineWithoutGrossGetsNothingEvenWhenLast() {
        assertThat(allocate("6", "4", "8", "0")).containsExactly("2.00", "4.00", "0.00");
        assertThat(RefundAllocation.allocate(new BigDecimal("3"), Arrays.asList(null, new BigDecimal("3"))))
                .extracting(BigDecimal::toPlainString).containsExactly("0.00", "3.00");
    }

    @Test
    void roundsHalfUpToCents() {
        assertThat(allocate("0.005", "1")).containsExactly("0.01");
        assertThat(allocate("1", "1.005", "1")).as("gross rounded to 1.01 first").containsExactly("0.50", "0.50");
    }

    @Test
    void requiresTheLines() {
        assertThatNullPointerException().isThrownBy(() -> RefundAllocation.allocate(BigDecimal.ONE, null));
    }

    private static List<String> allocate(String refunded, String... gross) {
        return RefundAllocation.allocate(refunded == null ? null : new BigDecimal(refunded),
                Arrays.stream(gross).map(BigDecimal::new).toList()).stream().map(BigDecimal::toPlainString).toList();
    }
}
