package dev.khmercraft.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderStateMachineTest {

    private static final Map<OrderStatus, Map<OrderStatus, Set<StatusActor>>> EXPECTED = Map.of(
            OrderStatus.PENDING, Map.of(
                    OrderStatus.CONFIRMED, Set.of(StatusActor.SELLER, StatusActor.ADMIN),
                    OrderStatus.CANCELLED, Set.of(StatusActor.BUYER, StatusActor.SELLER, StatusActor.ADMIN)),
            OrderStatus.CONFIRMED, Map.of(
                    OrderStatus.SHIPPED, Set.of(StatusActor.SELLER, StatusActor.ADMIN),
                    OrderStatus.CANCELLED, Set.of(StatusActor.SELLER, StatusActor.ADMIN)),
            OrderStatus.SHIPPED, Map.of(
                    OrderStatus.DELIVERED, Set.of(StatusActor.SELLER, StatusActor.ADMIN)));

    @Test
    void enforcesEveryTransitionInSpec194Matrix() {
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                for (StatusActor actor : StatusActor.values()) {
                    if (from == to) {
                        assertThatThrownBy(() -> OrderStateMachine.validateTransition(from, to, actor))
                                .isInstanceOf(AlreadyInStatusException.class)
                                .satisfies(ex -> assertThat(((AlreadyInStatusException) ex).getStatus()).isEqualTo(from));
                    } else if (EXPECTED.getOrDefault(from, Map.of()).getOrDefault(to, Set.of()).contains(actor)) {
                        assertThatCode(() -> OrderStateMachine.validateTransition(from, to, actor))
                                .doesNotThrowAnyException();
                    } else {
                        assertThatThrownBy(() -> OrderStateMachine.validateTransition(from, to, actor))
                                .isInstanceOf(IllegalTransitionException.class)
                                .satisfies(ex -> {
                                    IllegalTransitionException ite = (IllegalTransitionException) ex;
                                    assertThat(ite.getFrom()).isEqualTo(from);
                                    assertThat(ite.getTo()).isEqualTo(to);
                                    assertThat(ite.getActor()).isEqualTo(actor);
                                });
                    }
                }
            }
        }
    }

    @Test
    void availableActionsMatchesSpec194() {
        assertThat(OrderStateMachine.availableActions(OrderStatus.PENDING, StatusActor.BUYER))
                .containsExactly(OrderStatus.CANCELLED);
        assertThat(OrderStateMachine.availableActions(OrderStatus.CONFIRMED, StatusActor.BUYER))
                .isEmpty();
        assertThat(OrderStateMachine.availableActions(OrderStatus.PENDING, StatusActor.SELLER))
                .containsExactlyInAnyOrder(OrderStatus.CONFIRMED, OrderStatus.CANCELLED);
        assertThat(OrderStateMachine.availableActions(OrderStatus.CONFIRMED, StatusActor.SELLER))
                .containsExactlyInAnyOrder(OrderStatus.SHIPPED, OrderStatus.CANCELLED);
        assertThat(OrderStateMachine.availableActions(OrderStatus.SHIPPED, StatusActor.ADMIN))
                .containsExactly(OrderStatus.DELIVERED);
        assertThat(OrderStateMachine.availableActions(OrderStatus.DELIVERED, StatusActor.ADMIN))
                .isEmpty();
        assertThat(OrderStateMachine.availableActions(OrderStatus.CANCELLED, StatusActor.SELLER))
                .isEmpty();
    }

    @Test
    void paymentMethodInitialStatusFollowsBr14() {
        assertThat(PaymentMethod.COD.initialPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(PaymentMethod.ABA_PAYWAY.initialPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(PaymentMethod.POS_CASH.initialPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(PaymentMethod.POS_KHQR.initialPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(OrderStatus.DELIVERED.isTerminal()).isTrue();
        assertThat(OrderStatus.CANCELLED.isTerminal()).isTrue();
        assertThat(OrderStatus.PENDING.isTerminal()).isFalse();
    }
}
