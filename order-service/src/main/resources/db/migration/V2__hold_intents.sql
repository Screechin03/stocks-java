-- "I am about to ask the ledger to hold funds for this order."
-- Written BEFORE the ledger call, deleted in the same transaction that saves the order. So a row that stays behind
-- means: the hold may exist, the order doesn't. HoldSweeper finds those rows and releases the hold.
CREATE TABLE hold_intents (
    order_id    BIGINT      NOT NULL PRIMARY KEY,
    sweeping    BOOLEAN     NOT NULL,            -- true = the sweeper owns it; the order may no longer be saved
    created_at  DATETIME(6) NOT NULL,
    INDEX idx_hold_intents_created (created_at)
) ENGINE = InnoDB;

-- "this trader's open orders in TCS" without scanning their whole history
CREATE INDEX idx_orders_trader_symbol_status ON orders (trader_id, symbol, status);
