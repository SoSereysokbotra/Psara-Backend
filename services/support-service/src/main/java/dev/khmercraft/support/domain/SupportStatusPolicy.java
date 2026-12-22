package dev.khmercraft.support.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The support case status machine (§5.11, SUPPORT-2): {@code OPEN → IN_PROGRESS → WAITING_FOR_SELLER →
 * RESOLVED/CLOSED}. An admin may jump ahead (OPEN straight to RESOLVED or WAITING_FOR_SELLER), move between
 * IN_PROGRESS and WAITING_FOR_SELLER, and reopen a RESOLVED case; nothing leaves CLOSED, and nothing returns to
 * DRAFT or OPEN. The spec names only the main path, so the side moves are recorded in open-questions Q-109.
 *
 * <p>A reply is not a status change: it moves a case that is not CLOSED to the status the writer's role
 * implies, whatever it was (the legacy seller reply always set IN_PROGRESS).
 */
public final class SupportStatusPolicy {

    /** The answer for an admin's status change. */
    public enum Decision { ALLOWED, ALREADY_IN_STATUS, ILLEGAL }

    private static final Map<SupportStatus, Set<SupportStatus>> NEXT = new EnumMap<>(SupportStatus.class);

    static {
        NEXT.put(SupportStatus.DRAFT, EnumSet.of(SupportStatus.OPEN, SupportStatus.CLOSED));
        NEXT.put(SupportStatus.OPEN, EnumSet.of(
                SupportStatus.IN_PROGRESS, SupportStatus.WAITING_FOR_SELLER, SupportStatus.RESOLVED, SupportStatus.CLOSED));
        NEXT.put(SupportStatus.IN_PROGRESS, EnumSet.of(
                SupportStatus.WAITING_FOR_SELLER, SupportStatus.RESOLVED, SupportStatus.CLOSED));
        NEXT.put(SupportStatus.WAITING_FOR_SELLER, EnumSet.of(
                SupportStatus.IN_PROGRESS, SupportStatus.RESOLVED, SupportStatus.CLOSED));
        NEXT.put(SupportStatus.RESOLVED, EnumSet.of(SupportStatus.IN_PROGRESS, SupportStatus.CLOSED));
        NEXT.put(SupportStatus.CLOSED, EnumSet.noneOf(SupportStatus.class));
    }

    private SupportStatusPolicy() {
    }

    public static Decision change(SupportStatus from, SupportStatus to) {
        if (from == to) {
            return Decision.ALREADY_IN_STATUS;
        }
        return NEXT.get(from).contains(to) ? Decision.ALLOWED : Decision.ILLEGAL;
    }

    /** Whether a reply may be added: never to a CLOSED case (STORE-14). */
    public static boolean acceptsReplies(SupportStatus status) {
        return status != SupportStatus.CLOSED;
    }

    /**
     * The status after a reply: the support side asks the seller (WAITING_FOR_SELLER); the seller's or the
     * buyer's answer puts the case back with support (IN_PROGRESS).
     */
    public static SupportStatus afterReply(SenderRole writer) {
        return switch (writer) {
            case ADMIN, SUPPORT -> SupportStatus.WAITING_FOR_SELLER;
            case SELLER, BUYER -> SupportStatus.IN_PROGRESS;
        };
    }

    /** RESOLVED and CLOSED carry who settled the case and when. */
    public static boolean isSettled(SupportStatus status) {
        return status == SupportStatus.RESOLVED || status == SupportStatus.CLOSED;
    }
}
