-- Who traded what, at which price. postings already record the money movement, but not "bob bought 4 @ 2500",
-- and we need exactly that for average cost, profit/loss and the trade history in the UI.
-- Two rows per trade: one for the buyer, one for the seller. Written in the same transaction as the settlement.
CREATE TABLE fills (
    id           BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    trade_id     VARCHAR(64)  NOT NULL,
    order_id     BIGINT       NOT NULL,
    owner        VARCHAR(64)  NOT NULL,
    symbol       VARCHAR(16)  NOT NULL,
    side         VARCHAR(4)   NOT NULL,
    quantity     BIGINT       NOT NULL,
    price_paise  BIGINT       NOT NULL,
    created_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uk_fill UNIQUE (trade_id, side),
    INDEX idx_fills_owner (owner, id)
) ENGINE = InnoDB;
