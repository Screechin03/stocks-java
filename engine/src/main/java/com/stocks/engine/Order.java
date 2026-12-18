package com.stocks.engine;

import java.util.Objects;

/**
 * An order inside the engine. Identity fields are final; only {@code remaining} changes as the order fills.
 * Prices are in paise (₹1 = 100 paise). A MARKET order has price 0.
 *
 * Deliberately has no timestamp: time priority comes from the order's position in its price-level queue,
 * which keeps the engine deterministic on replay.
 */
public final class Order {

    private final long id;
    private final String symbol;
    private final Side side;
    private final OrderType type;
    private final long price;
    private final long quantity;
    private long remaining;

    public Order(long id, String symbol, Side side, OrderType type, long price, long quantity) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(type, "type");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive: " + quantity);
        }
        if (type == OrderType.LIMIT && price <= 0) {
            throw new IllegalArgumentException("limit price must be positive: " + price);
        }
        if (type == OrderType.MARKET && price != 0) {
            throw new IllegalArgumentException("market order must not have a price: " + price);
        }
        this.id = id;
        this.symbol = symbol;
        this.side = side;
        this.type = type;
        this.price = price;
        this.quantity = quantity;
        this.remaining = quantity;
    }

    public static Order limit(long id, String symbol, Side side, long price, long quantity) {
        return new Order(id, symbol, side, OrderType.LIMIT, price, quantity);
    }

    public static Order market(long id, String symbol, Side side, long quantity) {
        return new Order(id, symbol, side, OrderType.MARKET, 0, quantity);
    }

    /** An order as it was when a snapshot was taken: partly filled already, perhaps. */
    static Order restored(long id, String symbol, Side side, long price, long quantity, long remaining) {
        Order order = limit(id, symbol, side, price, quantity); // only limit orders ever rest
        if (remaining <= 0 || remaining > quantity) {
            throw new IllegalArgumentException("invalid remaining " + remaining + " for order " + id);
        }
        order.remaining = remaining;
        return order;
    }

    void fill(long qty) {
        if (qty <= 0 || qty > remaining) {
            throw new IllegalArgumentException(
                    "invalid fill " + qty + " for order " + id + " with remaining " + remaining);
        }
        remaining -= qty;
    }

    public boolean isFilled() {
        return remaining == 0;
    }

    public long id() { return id; }
    public String symbol() { return symbol; }
    public Side side() { return side; }
    public OrderType type() { return type; }
    public long price() { return price; }
    public long quantity() { return quantity; }
    public long remaining() { return remaining; }
    public long filled() { return quantity - remaining; }

    @Override
    public String toString() {
        return "Order{id=" + id + ", " + side + " " + type + " " + symbol
                + " " + remaining + "/" + quantity + " @ " + price + "}";
    }
}
