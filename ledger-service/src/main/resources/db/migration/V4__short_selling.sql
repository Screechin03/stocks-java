-- Selling shares you don't have. They are borrowed when the order is placed, so from then on the order is a normal one.
--   bob / TCS / BORROWED  -10   bob owes 10 shares: the ONLY customer account that may be negative, and never positive
--   bob / INR / MARGIN          what the sale brought in, plus a deposit of 20%. Locked until he gives the shares back
ALTER TABLE accounts
    DROP CHECK chk_account_kind,
    DROP CHECK chk_account_non_negative,
    MODIFY asset VARCHAR(40) NOT NULL,       -- option contracts have long names: NIFTY50-2612291530-26000-C
    ADD CONSTRAINT chk_account_kind CHECK (kind IN ('AVAILABLE', 'HELD', 'MARGIN', 'BORROWED', 'EXTERNAL')),
    ADD CONSTRAINT chk_account_sign CHECK (kind = 'EXTERNAL' OR (kind = 'BORROWED' AND balance <= 0)
                                           OR (kind <> 'BORROWED' AND balance >= 0)),
    ADD INDEX idx_accounts_asset (asset, kind);    -- "who holds this option?" when it expires

-- INSTANT: MySQL only changes the table's description. These tables have a million rows.
-- holds.hold_price_paise means, for a SHORT: the deposit per share.
ALTER TABLE holds ADD COLUMN purpose VARCHAR(8) NOT NULL DEFAULT 'NORMAL', ALGORITHM = INSTANT;
ALTER TABLE fills ADD COLUMN purpose VARCHAR(8) NOT NULL DEFAULT 'NORMAL', ALGORITHM = INSTANT;

-- One row per trader and stock. It is an outbox as well: version > published_version means Kafka doesn't know yet.
CREATE TABLE shorts (
    owner              VARCHAR(64) NOT NULL,
    symbol             VARCHAR(16) NOT NULL,
    quantity           BIGINT      NOT NULL DEFAULT 0,   -- sold, and not given back yet
    closing            BIGINT      NOT NULL DEFAULT 0,   -- of those: in an order that is buying them back right now
    collateral_paise   BIGINT      NOT NULL DEFAULT 0,   -- this position's part of the MARGIN account
    version            BIGINT      NOT NULL DEFAULT 0,
    published_version  BIGINT      NOT NULL DEFAULT 0,
    PRIMARY KEY (owner, symbol),
    CONSTRAINT chk_shorts CHECK (closing >= 0 AND closing <= quantity AND collateral_paise >= 0)
) ENGINE = InnoDB;
