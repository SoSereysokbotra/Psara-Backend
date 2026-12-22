package dev.khmercraft.pos.domain;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * POS numbers (BR-07): {@code KC-POS-YYMMDD-XXXXXX} for a sale and for a Bakong KHQR bill, and
 * {@code KC-RF-YYMMDD-XXXXXX} for a refund. The UTC date and six uppercase base-36 characters follow the
 * marketplace generator; the {@code KC-POS-} prefix keeps them apart from marketplace numbers.
 */
public final class PosNumbers {

    public static final String SALE_PREFIX = "KC-POS-";
    public static final String REFUND_PREFIX = "KC-RF-";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyMMdd").withZone(ZoneOffset.UTC);
    private static final char[] BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();
    private static final int SUFFIX_LENGTH = 6;

    private final Clock clock;
    private final RandomGenerator random;

    public PosNumbers(Clock clock) {
        this(clock, new SecureRandom());
    }

    public PosNumbers(Clock clock, RandomGenerator random) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
    }

    public String nextSaleNumber() {
        return next(SALE_PREFIX);
    }

    public String nextRefundNumber() {
        return next(REFUND_PREFIX);
    }

    private String next(String prefix) {
        StringBuilder number = new StringBuilder(24).append(prefix).append(DATE.format(clock.instant())).append('-');
        for (int i = 0; i < SUFFIX_LENGTH; i++) {
            number.append(BASE36[random.nextInt(BASE36.length)]);
        }
        return number.toString();
    }
}
