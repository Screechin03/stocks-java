-- Cassandra tables are designed from the QUERY, not from the data. Ours is: "this trader's trades, newest first, all
-- of them or in one stock, one page at a time". There are no joins and no useful way to sort or filter later, so the
-- primary key has to answer that question by itself.

CREATE KEYSPACE IF NOT EXISTS history
    WITH replication = {'class': 'NetworkTopologyStrategy', 'datacenter1': 1};  -- production: 3 copies

-- PRIMARY KEY ((partition key), clustering key)
--   partition key   decides WHICH NODES have the row. One page = one partition = one node to ask.
--   clustering key  decides the ORDER ON DISK inside the partition. "Newest first" is just reading from the top.
--
-- scope is 'ALL' or a symbol: every fill is written TWICE. Storing data once per query is normal here; disk is cheap,
-- and asking every node is not.
--
-- day keeps partitions small. Without it a busy bot's partition would grow forever, and big partitions are the most
-- common way to ruin a Cassandra cluster (rule of thumb: stay under 100 MB).
CREATE TABLE IF NOT EXISTS history.fills (
    trader       text,
    scope        text,
    day          date,
    fill_id      bigint,
    at           timestamp,
    trade_id     text,
    order_id     bigint,
    symbol       text,
    side         text,
    quantity     bigint,
    price_paise  bigint,
    PRIMARY KEY ((trader, scope, day), fill_id)
) WITH CLUSTERING ORDER BY (fill_id DESC);

-- On which days did this trader trade? Without this we'd have to try every day since the beginning.
CREATE TABLE IF NOT EXISTS history.trading_days (
    trader  text,
    scope   text,
    day     date,
    PRIMARY KEY ((trader, scope), day)
) WITH CLUSTERING ORDER BY (day DESC);
