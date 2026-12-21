package dev.khmercraft.order.domain;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Generates marketplace order numbers in {@code KC-YYMMDD-XXXXXX} format (BR-07, P5-T3): UTC date
 * of creation followed by 6 uppercase base-36 characters.
 */
public final class OrderNumberGenerator {

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC);
    private static final char[] BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();
    private static final int SUFFIX_LENGTH = 6;

    private final Clock clock;
    private final SecureRandom random;

    public OrderNumberGenerator(Clock clock) {
        this(clock, new SecureRandom());
    }

    public OrderNumberGenerator(Clock clock, SecureRandom random) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
    }

    public String nextMarketplaceNumber() {
        String datePart = DATE_FORMAT.format(clock.instant());
        StringBuilder sb = new StringBuilder(16);
        sb.append("KC-").append(datePart).append('-');
        for (int i = 0; i < SUFFIX_LENGTH; i++) {
            sb.append(BASE36[random.nextInt(BASE36.length)]);
        }
        return sb.toString();
    }
}
