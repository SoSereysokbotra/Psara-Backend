package dev.khmercraft.payment.payway;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Generates unique <=20-char PayWay {@code tran_id} values per §19.7: {@code KC<base36(now)><10hex>}. */
@Component
public class PaywayTranIdGenerator {

    private static final int MAX_LEN = 20;

    private final Clock clock;
    private final SecureRandom random;

    @Autowired
    public PaywayTranIdGenerator(Clock clock) {
        this(clock, new SecureRandom());
    }

    PaywayTranIdGenerator(Clock clock, SecureRandom random) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.random = Objects.requireNonNull(random, "random must not be null");
    }

    public String nextTranId() {
        String timePart = Long.toString(clock.millis(), 36);
        byte[] bytes = new byte[5];
        random.nextBytes(bytes);
        String hexPart = HexFormat.of().formatHex(bytes);
        String raw = ("KC" + timePart + hexPart).toUpperCase(Locale.ROOT);
        return raw.length() > MAX_LEN ? raw.substring(0, MAX_LEN) : raw;
    }
}
