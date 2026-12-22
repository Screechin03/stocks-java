-- Every trade with the dealer. Written BEFORE the ledger is asked, so nothing can happen in the ledger that this table
-- doesn't know about: a PENDING row is a promise to finish the job (see Sweeper).
CREATE TABLE deals (
    id           BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    request_id   VARCHAR(64)  NOT NULL,          -- chosen by the browser: pressing twice makes one deal
    trader       VARCHAR(64)  NOT NULL,
    contract     VARCHAR(40)  NOT NULL,
    expires_at   DATETIME(6)  NOT NULL,          -- also in the name, but this way it can be searched
    side         VARCHAR(4)   NOT NULL,
    quantity     BIGINT       NOT NULL,
    price_paise  BIGINT       NOT NULL,          -- per unit
    spot_paise   BIGINT       NOT NULL,          -- the underlying when it was priced
    status       VARCHAR(8)   NOT NULL,
    reason       VARCHAR(200),
    created_at   DATETIME(6)  NOT NULL,
    updated_at   DATETIME(6)  NOT NULL,
    CONSTRAINT one_deal_per_request UNIQUE (trader, request_id),
    CONSTRAINT ck_deal_side CHECK (side IN ('BUY', 'SELL')),
    CONSTRAINT ck_deal_status CHECK (status IN ('PENDING', 'DONE', 'REFUSED')),
    CONSTRAINT ck_deal_quantity CHECK (quantity > 0),
    INDEX idx_deals_status (status, created_at),
    INDEX idx_deals_expiry (expires_at, status),
    INDEX idx_deals_trader (trader, id)
) ENGINE = InnoDB;

-- One row per contract that expired. The fixing, the underlying's price at expiry, is written ONCE and before anybody is
-- paid: after a crash the payout is repeated with the same price, and the ledger ignores who was paid already.
CREATE TABLE settlements (
    contract      VARCHAR(40)  NOT NULL PRIMARY KEY,
    spot_paise    BIGINT       NOT NULL,
    payout_paise  BIGINT       NOT NULL,         -- per unit
    fixed_at      DATETIME(6)  NOT NULL,
    paid_at       DATETIME(6)
) ENGINE = InnoDB;
