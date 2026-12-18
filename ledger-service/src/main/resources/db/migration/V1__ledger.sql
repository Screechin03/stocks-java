-- Double-entry ledger. Flyway runs this once and records it in flyway_schema_history; never edit it after it
-- has run anywhere. Schema changes go in a NEW file (V2__...), exactly like code changes go in new commits.
--
-- Amounts are BIGINT in the smallest unit: paise for INR, whole shares for stocks. Never DECIMAL-as-float, never DOUBLE.

-- One row per (owner, asset, kind). A trader has, for example:
--   alice / INR      / AVAILABLE   money she can spend
--   alice / INR      / HELD        money reserved for her open buy orders
--   alice / RELIANCE / AVAILABLE   shares she can sell
--   alice / RELIANCE / HELD        shares reserved for her open sell orders
-- EXTERNAL accounts represent the outside world: depositing ₹1000 moves it from SYSTEM/INR/EXTERNAL (which goes
-- negative) to alice/INR/AVAILABLE. That's why every asset's balances always sum to exactly zero.
CREATE TABLE accounts (
    id       BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner    VARCHAR(64) NOT NULL,
    asset    VARCHAR(16) NOT NULL,
    kind     VARCHAR(16) NOT NULL,
    balance  BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uk_account UNIQUE (owner, asset, kind),
    CONSTRAINT chk_account_kind CHECK (kind IN ('AVAILABLE', 'HELD', 'EXTERNAL')),
    -- Last line of defence: even if application code has a bug, MySQL refuses a negative customer balance.
    CONSTRAINT chk_account_non_negative CHECK (kind = 'EXTERNAL' OR balance >= 0)
) ENGINE = InnoDB;

-- One row per business event that moved value. `reference` is the IDEMPOTENCY KEY:
--   hold:<orderId>   settle:<tradeId>   release:<orderId>   deposit:<client reference>
-- The UNIQUE constraint makes "process this event twice" physically impossible.
CREATE TABLE journal_entries (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    reference   VARCHAR(100) NOT NULL,
    entry_type  VARCHAR(16)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uk_journal_reference UNIQUE (reference)
) ENGINE = InnoDB;

-- The lines of an entry. Signed amounts; for every entry, the amounts of each asset sum to ZERO.
-- Money is never created or destroyed, only moved. That's the whole idea of double entry.
CREATE TABLE postings (
    id          BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    entry_id    BIGINT NOT NULL,
    account_id  BIGINT NOT NULL,
    amount      BIGINT NOT NULL,
    CONSTRAINT fk_posting_entry   FOREIGN KEY (entry_id)   REFERENCES journal_entries (id),
    CONSTRAINT fk_posting_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    INDEX idx_postings_account (account_id)
) ENGINE = InnoDB;

-- What each open order has reserved, so settlement and release know how much to move.
-- hold_price_paise: price per share the BUY hold was sized at (limit price, or the upper price band for market
-- buys). If a trade executes cheaper, the difference goes back to the buyer.
CREATE TABLE holds (
    order_id          BIGINT      NOT NULL PRIMARY KEY,
    owner             VARCHAR(64) NOT NULL,
    symbol            VARCHAR(16) NOT NULL,
    side              VARCHAR(4)  NOT NULL,
    hold_price_paise  BIGINT      NOT NULL,
    quantity          BIGINT      NOT NULL,
    open_quantity     BIGINT      NOT NULL,
    created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT chk_hold_side CHECK (side IN ('BUY', 'SELL')),
    CONSTRAINT chk_hold_open CHECK (open_quantity >= 0 AND open_quantity <= quantity)
) ENGINE = InnoDB;
