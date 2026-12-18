-- DATETIME(6), not TIMESTAMP: MySQL TIMESTAMP stops at 2038-01-19. All times are stored in UTC.

CREATE TABLE orders (
    id               BIGINT      NOT NULL PRIMARY KEY,   -- assigned by OrderIdGenerator, not AUTO_INCREMENT:
                                                         -- we need the ID before the insert, to place the hold
    trader_id        VARCHAR(64) NOT NULL,
    symbol           VARCHAR(16) NOT NULL,
    side             VARCHAR(4)  NOT NULL,
    order_type       VARCHAR(8)  NOT NULL,
    price_paise      BIGINT      NOT NULL,
    quantity         BIGINT      NOT NULL,
    filled_quantity  BIGINT      NOT NULL,
    status           VARCHAR(20) NOT NULL,
    reject_reason    VARCHAR(255),
    last_sequence    BIGINT      NOT NULL,
    created_at       DATETIME(6) NOT NULL,
    updated_at       DATETIME(6) NOT NULL,
    version          BIGINT      NOT NULL,               -- optimistic locking (JPA @Version)
    INDEX idx_orders_trader (trader_id, created_at)
) ENGINE = InnoDB;

-- THE OUTBOX. A message to Kafka is first written HERE, in the same transaction as the order itself.
-- Either both exist or neither does. A background relay then copies unpublished rows to Kafka.
CREATE TABLE outbox (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,  -- relay order = insert order
    topic         VARCHAR(100) NOT NULL,
    message_key   VARCHAR(100) NOT NULL,
    payload       TEXT         NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    published_at  DATETIME(6),
    INDEX idx_outbox_unpublished (published_at, id)
) ENGINE = InnoDB;
