CREATE TABLE strategies (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    trader_id     VARCHAR(64)  NOT NULL,
    symbol        VARCHAR(16)  NOT NULL,
    rule          JSON         NOT NULL,   -- a new kind of rule needs no new column. We never search inside it.
    seconds       INT          NOT NULL,
    budget_paise  BIGINT       NOT NULL,
    cash_paise    BIGINT       NOT NULL,
    quantity      BIGINT       NOT NULL,
    last_bar      BIGINT       NOT NULL,
    status        VARCHAR(12)  NOT NULL,
    reason        VARCHAR(255),
    created_at    DATETIME(6)  NOT NULL,
    updated_at    DATETIME(6)  NOT NULL,
    INDEX idx_strategies_trader (trader_id, id),
    INDEX idx_strategies_status (status),
    CONSTRAINT ck_no_short CHECK (quantity >= 0)
) ENGINE = InnoDB;

-- Written BEFORE the order is placed. After a crash we find it here and ask again with the same request_id.
-- open_for is the strategy's ID while the outcome is unknown, then NULL. UNIQUE ignores NULLs, so the database itself
-- makes sure that a strategy has at most one order on the way.
CREATE TABLE decisions (
    request_id    VARCHAR(64)  NOT NULL PRIMARY KEY,
    strategy_id   BIGINT       NOT NULL,
    open_for      BIGINT,
    side          VARCHAR(4)   NOT NULL,
    quantity      BIGINT       NOT NULL,
    order_id      BIGINT,
    filled        BIGINT,
    value_paise   BIGINT,
    created_at    DATETIME(6)  NOT NULL,
    CONSTRAINT uk_one_open UNIQUE (open_for),
    INDEX idx_decisions_strategy (strategy_id, created_at)
) ENGINE = InnoDB;
