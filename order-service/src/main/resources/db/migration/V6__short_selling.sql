-- Why somebody sells or buys: their own shares, or borrowed ones. See com.stocks.contracts.Purpose.
ALTER TABLE orders ADD COLUMN purpose VARCHAR(8) NOT NULL DEFAULT 'NORMAL', ALGORITHM = INSTANT;

-- forced = not the trader's wish: the exchange buys borrowed shares back before the security is used up.
ALTER TABLE triggers
    ADD COLUMN purpose VARCHAR(8) NOT NULL DEFAULT 'NORMAL',
    ADD COLUMN forced  BOOLEAN    NOT NULL DEFAULT FALSE,
    ALGORITHM = INSTANT;

-- The newest message about each short position that we acted on. Kafka may deliver old ones again.
CREATE TABLE short_versions (
    trader_id  VARCHAR(64) NOT NULL,
    symbol     VARCHAR(16) NOT NULL,
    version    BIGINT      NOT NULL,
    PRIMARY KEY (trader_id, symbol)
) ENGINE = InnoDB;
