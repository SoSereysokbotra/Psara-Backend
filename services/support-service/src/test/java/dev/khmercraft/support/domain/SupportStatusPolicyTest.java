package dev.khmercraft.support.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.support.domain.SupportStatusPolicy.Decision;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class SupportStatusPolicyTest {

    /** The table, written out independently of the policy: from → every status it may move to. */
    private static final Map<SupportStatus, Set<SupportStatus>> ALLOWED = Map.of(
            SupportStatus.DRAFT, EnumSet.of(SupportStatus.OPEN, SupportStatus.CLOSED),
            SupportStatus.OPEN, EnumSet.of(SupportStatus.IN_PROGRESS, SupportStatus.WAITING_FOR_SELLER,
                    SupportStatus.RESOLVED, SupportStatus.CLOSED),
            SupportStatus.IN_PROGRESS, EnumSet.of(SupportStatus.WAITING_FOR_SELLER, SupportStatus.RESOLVED,
                    SupportStatus.CLOSED),
            SupportStatus.WAITING_FOR_SELLER, EnumSet.of(SupportStatus.IN_PROGRESS, SupportStatus.RESOLVED,
                    SupportStatus.CLOSED),
            SupportStatus.RESOLVED, EnumSet.of(SupportStatus.IN_PROGRESS, SupportStatus.CLOSED),
            SupportStatus.CLOSED, EnumSet.noneOf(SupportStatus.class));

    static Stream<Arguments> everyPair() {
        return Stream.of(SupportStatus.values())
                .flatMap(from -> Stream.of(SupportStatus.values()).map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @MethodSource("everyPair")
    void everyMoveIsDecidedByTheTable(SupportStatus from, SupportStatus to) {
        Decision expected = from == to ? Decision.ALREADY_IN_STATUS
                : ALLOWED.get(from).contains(to) ? Decision.ALLOWED : Decision.ILLEGAL;
        assertThat(SupportStatusPolicy.change(from, to)).isEqualTo(expected);
    }

    @Test
    @DisplayName("SUPPORT-2: OPEN → RESOLVED and OPEN → WAITING_FOR_SELLER are allowed; nothing leaves CLOSED")
    void support2() {
        assertThat(SupportStatusPolicy.change(SupportStatus.OPEN, SupportStatus.RESOLVED)).isEqualTo(Decision.ALLOWED);
        assertThat(SupportStatusPolicy.change(SupportStatus.OPEN, SupportStatus.WAITING_FOR_SELLER)).isEqualTo(Decision.ALLOWED);
        for (SupportStatus to : EnumSet.complementOf(EnumSet.of(SupportStatus.CLOSED))) {
            assertThat(SupportStatusPolicy.change(SupportStatus.CLOSED, to)).as(to.name()).isEqualTo(Decision.ILLEGAL);
        }
    }

    @ParameterizedTest
    @EnumSource(SupportStatus.class)
    void onlyAClosedCaseRefusesReplies(SupportStatus status) {
        assertThat(SupportStatusPolicy.acceptsReplies(status)).isEqualTo(status != SupportStatus.CLOSED);
    }

    @ParameterizedTest
    @EnumSource(SupportStatus.class)
    void resolvedAndClosedAreSettled(SupportStatus status) {
        assertThat(SupportStatusPolicy.isSettled(status))
                .isEqualTo(status == SupportStatus.RESOLVED || status == SupportStatus.CLOSED);
    }

    @Test
    void aReplyHandsTheCaseToTheOtherSide() {
        assertThat(SupportStatusPolicy.afterReply(SenderRole.SELLER)).isEqualTo(SupportStatus.IN_PROGRESS);
        assertThat(SupportStatusPolicy.afterReply(SenderRole.BUYER)).isEqualTo(SupportStatus.IN_PROGRESS);
        assertThat(SupportStatusPolicy.afterReply(SenderRole.ADMIN)).isEqualTo(SupportStatus.WAITING_FOR_SELLER);
        assertThat(SupportStatusPolicy.afterReply(SenderRole.SUPPORT)).isEqualTo(SupportStatus.WAITING_FOR_SELLER);
    }
}
