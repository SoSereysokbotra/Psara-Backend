package dev.khmercraft.common.api;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** The {@code /api/v1} money shape, {@code {"amount":"12.50","currency":"USD"}}. */
public record MoneyResponse(String amount, String currency) {

    public static MoneyResponse usd(BigDecimal amount) {
        return amount == null ? null
                : new MoneyResponse(amount.setScale(2, RoundingMode.HALF_UP).toPlainString(), "USD");
    }
}
