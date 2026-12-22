-- Idempotency keys. A caller that got no answer asks again with the same request_id, and gets the order it already has
-- instead of a second one. The PRIMARY KEY decides when two identical requests arrive at the same moment.
CREATE TABLE order_requests (
    request_id  VARCHAR(64) NOT NULL PRIMARY KEY,
    order_id    BIGINT      NOT NULL
) ENGINE = InnoDB;
