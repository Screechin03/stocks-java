package com.stocks.order.messaging;

import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;

/**
 * How the order service hands commands to the matching engine.
 *
 * Phase 2 had an in-process implementation; Phase 3 replaced it with Kafka. OrderService only knows this
 * interface, which is why it barely changed. Results come back asynchronously on the executions topic.
 */
public interface EngineGateway {

    /** @throws EngineUnavailableException if the command could not be durably handed over */
    void submit(NewOrder command);

    /** @throws EngineUnavailableException if the command could not be durably handed over */
    void cancel(CancelOrder command);

    class EngineUnavailableException extends RuntimeException {
        public EngineUnavailableException(Throwable cause) {
            super("matching engine unavailable: " + cause.getMessage(), cause);
        }
    }
}
