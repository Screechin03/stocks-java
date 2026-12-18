-- Instruments that were added while the exchange is running. The four house stocks stay in application.yml.
-- `source` is what the outside world calls it (e.g. ^NSEI). UNIQUE: one real index can't be listed twice under two names.
CREATE TABLE listings (
    symbol       VARCHAR(16) NOT NULL PRIMARY KEY,
    name         VARCHAR(80) NOT NULL,
    source       VARCHAR(32) NOT NULL,
    lower_paise  BIGINT      NOT NULL,
    upper_paise  BIGINT      NOT NULL,
    created_at   DATETIME(6) NOT NULL,
    CONSTRAINT uk_listing_source UNIQUE (source)
) ENGINE = InnoDB;

-- "Sell 10 if the price falls to 2480, or rises to 2600." Stop-loss and target are ONE row, so they can't both fire:
-- the first one to be reached changes the status, and then there is nothing left for the other one to change.
--
-- WAITING -> FIRED -> DONE (an order was placed) or FAILED (e.g. the shares are gone)
--        \-> CANCELLED
CREATE TABLE triggers (
    id               BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    trader_id        VARCHAR(64) NOT NULL,
    symbol           VARCHAR(16) NOT NULL,
    side             VARCHAR(4)  NOT NULL,
    quantity         BIGINT      NOT NULL,
    lower_paise      BIGINT,                 -- fires at this price or below
    upper_paise      BIGINT,                 -- fires at this price or above
    status           VARCHAR(12) NOT NULL,
    armed_at         DATETIME(6) NOT NULL,   -- trades from before this moment don't count
    fired_paise      BIGINT,
    order_id         BIGINT,                 -- the order of the CURRENT attempt, also its fencing token
    next_attempt_at  DATETIME(6),            -- FIRED: nobody may start a new attempt before this (a lease)
    reason           VARCHAR(255),
    created_at       DATETIME(6) NOT NULL,
    updated_at       DATETIME(6) NOT NULL,
    INDEX idx_triggers_watch (status, symbol),
    INDEX idx_triggers_due (status, next_attempt_at),
    INDEX idx_triggers_trader (trader_id, updated_at)
) ENGINE = InnoDB;
