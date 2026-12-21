package dev.khmercraft.order.domain;

/** Raised when a status transition requests the order's current status (409 ALREADY_IN_STATUS). */
public class AlreadyInStatusException extends RuntimeException {

    private final OrderStatus status;

    public AlreadyInStatusException(OrderStatus status) {
        super("Order is already in status " + status);
        this.status = status;
    }

    public OrderStatus getStatus() {
        return status;
    }
}
