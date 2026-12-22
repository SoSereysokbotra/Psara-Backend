package dev.khmercraft.payout.domain;

/** PAYOUT-11: account numbers outside the owner's own full view show only the last four digits. */
public final class AccountMask {

    private AccountMask() {
    }

    /**
     * The last four digits after a bullet prefix. Separators are ignored, so {@code 000 123 456 789}
     * shows {@code •••• 6789} (legacy took the last four characters, space included).
     */
    public static String mask(String accountNumber) {
        if (accountNumber == null) {
            return null;
        }
        String digits = accountNumber.replaceAll("[^0-9]", "");
        if (digits.length() <= 4) {
            return accountNumber;
        }
        return "•••• " + digits.substring(digits.length() - 4);
    }
}
