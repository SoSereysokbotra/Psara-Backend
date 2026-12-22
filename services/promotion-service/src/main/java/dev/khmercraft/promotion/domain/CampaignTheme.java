package dev.khmercraft.promotion.domain;

import java.util.Arrays;
import java.util.Optional;

/** §19.2 CampaignTheme: the legacy lower-case, hyphenated values are the contract (views render {@link #value()}). */
public enum CampaignTheme {
    PCHUM_BEN("pchum-ben"),
    WATER_FESTIVAL("water-festival"),
    KHMER_NEW_YEAR("khmer-new-year"),
    LOCAL_PRIDE("local-pride"),
    GENERAL("general");

    private final String value;

    CampaignTheme(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Optional<CampaignTheme> parse(String value) {
        return Arrays.stream(values()).filter(theme -> theme.value.equals(value)).findFirst();
    }
}
