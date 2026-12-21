package dev.khmercraft.order.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Spec §19.4 order lifecycle state machine — the single authority for legal transitions (P5-T4).
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Map<OrderStatus, Set<StatusActor>>> TRANSITIONS = buildMatrix();

    private OrderStateMachine() {
    }

    public static void validateTransition(OrderStatus from, OrderStatus to, StatusActor actor) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(actor, "actor");

        if (from == to) {
            throw new AlreadyInStatusException(from);
        }
        Set<StatusActor> allowedActors = TRANSITIONS.getOrDefault(from, Map.of()).get(to);
        if (allowedActors == null || !allowedActors.contains(actor)) {
            throw new IllegalTransitionException(from, to, actor);
        }
    }

    public static List<OrderStatus> availableActions(OrderStatus current, StatusActor actor) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(actor, "actor");

        Map<OrderStatus, Set<StatusActor>> targets = TRANSITIONS.get(current);
        if (targets == null) {
            return List.of();
        }
        return targets.entrySet().stream()
                .filter(entry -> entry.getValue().contains(actor))
                .map(Map.Entry::getKey)
                .toList();
    }

    private static Map<OrderStatus, Map<OrderStatus, Set<StatusActor>>> buildMatrix() {
        Map<OrderStatus, Map<OrderStatus, Set<StatusActor>>> matrix = new EnumMap<>(OrderStatus.class);

        Map<OrderStatus, Set<StatusActor>> fromPending = new EnumMap<>(OrderStatus.class);
        fromPending.put(OrderStatus.CONFIRMED, EnumSet.of(StatusActor.SELLER, StatusActor.ADMIN));
        fromPending.put(OrderStatus.CANCELLED, EnumSet.of(StatusActor.BUYER, StatusActor.SELLER, StatusActor.ADMIN));
        matrix.put(OrderStatus.PENDING, Map.copyOf(fromPending));

        Map<OrderStatus, Set<StatusActor>> fromConfirmed = new EnumMap<>(OrderStatus.class);
        fromConfirmed.put(OrderStatus.SHIPPED, EnumSet.of(StatusActor.SELLER, StatusActor.ADMIN));
        fromConfirmed.put(OrderStatus.CANCELLED, EnumSet.of(StatusActor.SELLER, StatusActor.ADMIN));
        matrix.put(OrderStatus.CONFIRMED, Map.copyOf(fromConfirmed));

        Map<OrderStatus, Set<StatusActor>> fromShipped = new EnumMap<>(OrderStatus.class);
        fromShipped.put(OrderStatus.DELIVERED, EnumSet.of(StatusActor.SELLER, StatusActor.ADMIN));
        matrix.put(OrderStatus.SHIPPED, Map.copyOf(fromShipped));

        return Map.copyOf(matrix);
    }
}
