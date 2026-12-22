package com.stocks.contracts;

/** Kafka topic names and sizing, in one place so no service can misspell them. */
public final class Topics {

    private Topics() {
    }

    /** Commands INTO the engine (new order, cancel). Key = symbol. Written by order-service. */
    public static final String ORDERS = "orders";

    /** Facts OUT of the engine (trades, order state changes). Key = symbol. Written by engine-service. */
    public static final String EXECUTIONS = "executions";

    /** The engine's own snapshots, one per "orders" partition. Compacted. Nobody else reads it. */
    public static final String ENGINE_SNAPSHOTS = "engine-snapshots";

    /** Who bought or sold what (two per trade). Key = trader. Written by ledger-service after settlement. */
    public static final String FILLS = "fills";

    /** What each trader has borrowed (see ShortChanged). Key = trader and symbol. Compacted. Written by ledger-service. */
    public static final String SHORTS = "shorts";

    /**
     * Partitions per topic = the maximum number of engine threads that can work in parallel.
     * Every symbol hashes to exactly one partition, so all orders for one symbol stay in order.
     * Can be increased later, but that re-maps symbols to partitions, so pick generously up front.
     */
    public static final int PARTITIONS = 3;
}
