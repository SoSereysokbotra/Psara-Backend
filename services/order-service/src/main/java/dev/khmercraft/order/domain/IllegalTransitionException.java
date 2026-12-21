package dev.khmercraft.order.domain;

/** Raised when a transition is not permitted by §19.4 (409 ILLEGAL_TRANSITION). */
public class IllegalTransitionException extends RuntimeException {

    private final OrderStatus from;
    private final OrderStatus to;
    private final StatusActor actor;

    public IllegalTransitionException(OrderStatus from, OrderStatus to, StatusActor actor) {
        super("Actor " + actor + " cannot transition order from " + from + " to " + to);
        this.from = from;
        this.to = to;
        this.actor = actor;
    }

    public OrderStatus getFrom() {
        return from;
    }

    public OrderStatus getTo() {
        return to;
    }

    public StatusActor getActor() {
        return actor;
    }
}
