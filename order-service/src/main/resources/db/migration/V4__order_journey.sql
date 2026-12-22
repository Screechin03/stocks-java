-- For measuring: which order is in this message (NULL for a cancel), and which trace it belongs to (NULL if not traced).
-- MySQL 8 adds a column by changing only the table's description (ALGORITHM=INSTANT), however many rows there are.
ALTER TABLE outbox
    ADD COLUMN new_order_id BIGINT NULL,
    ADD COLUMN trace_parent VARCHAR(55) NULL,
    ALGORITHM = INSTANT;
