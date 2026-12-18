package com.stocks.order.service;

/** Business exceptions. The API layer maps each one to an HTTP status in ApiExceptionHandler. */
public final class OrderExceptions {

    private OrderExceptions() {
    }

    /** The request is well-formed but breaks a business rule (unknown symbol, bad tick size...). → 400 */
    public static class OrderRejectedException extends RuntimeException {
        public OrderRejectedException(String message) {
            super(message);
        }
    }

    /** No such order, or it belongs to someone else (we don't reveal which). → 404 */
    public static class OrderNotFoundException extends RuntimeException {
        public OrderNotFoundException(long id) {
            super("order " + id + " not found");
        }
    }

    /** Placing the order took so long that the sweeper already gave its funds back. Nothing was placed. → 503 */
    public static class HoldExpiredException extends RuntimeException {
        public HoldExpiredException(long id) {
            super("order " + id + " took too long; its hold was released");
        }
    }

    /** The order is already filled, cancelled or expired. → 409 */
    public static class OrderNotCancellableException extends RuntimeException {
        public OrderNotCancellableException(long id, Object status) {
            super("order " + id + " cannot be cancelled in status " + status);
        }
    }

    /** No such trigger, or it belongs to someone else. → 404 */
    public static class TriggerNotFoundException extends RuntimeException {
        public TriggerNotFoundException(long id) {
            super("trigger " + id + " not found");
        }
    }

    /** It fired or was cancelled a moment ago. → 409 */
    public static class TriggerOverException extends RuntimeException {
        public TriggerOverException() {
            super("too late, this one has already fired or was cancelled");
        }
    }
}
