package dev.khmercraft.admin.domain;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Keeps only IP address literals for the {@code inet} column of {@code admin_audit_log} (Q-124): anything else would
 * fail the insert and dead-letter an otherwise valid audit record, so it is stored as null instead. Never resolves a
 * host name.
 */
public final class AuditAddresses {

    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9A-Fa-f:.]{2,45}$");

    private AuditAddresses() {
    }

    /** The address in canonical text form, or {@code null} when {@code raw} is not an IPv4 or IPv6 literal. */
    public static String literalOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = raw.trim();
        var v4 = IPV4.matcher(candidate);
        if (v4.matches()) {
            for (int group = 1; group <= 4; group++) {
                if (Integer.parseInt(v4.group(group)) > 255) {
                    return null;
                }
            }
            return candidate;
        }
        if (candidate.indexOf(':') >= 0 && IPV6.matcher(candidate).matches()) {
            try {
                // A string with a colon is parsed as an IPv6 literal; no lookup happens.
                return InetAddress.getByName(candidate).getHostAddress();
            } catch (UnknownHostException | IllegalArgumentException malformed) {
                return null;
            }
        }
        return null;
    }
}
