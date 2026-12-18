-- The fills table doubles as an OUTBOX: a fill is written in the settlement transaction, then FillRelay copies it to Kafka.
-- NULL = not published yet. That includes every fill from before this migration, so the history starts complete.
ALTER TABLE fills
    ADD COLUMN published_at DATETIME(6) NULL,
    ADD INDEX idx_fills_unpublished (published_at, id);
