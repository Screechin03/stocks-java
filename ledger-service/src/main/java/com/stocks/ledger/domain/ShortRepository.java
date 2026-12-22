package com.stocks.ledger.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class ShortRepository {

    /** Which position: one per trader and stock. */
    record Key(String owner, String symbol) {
        static Key of(Hold hold) {
            return new Key(hold.owner(), hold.symbol());
        }
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    public ShortRepository(JdbcClient jdbc, JdbcTemplate batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    /** Makes sure the row exists, so that there is something to lock. */
    ShortPosition lockOrCreate(Key key) {
        jdbc.sql("INSERT INTO shorts (owner, symbol) VALUES (:owner, :symbol) ON DUPLICATE KEY UPDATE owner = owner")
                .param("owner", key.owner()).param("symbol", key.symbol()).update();
        return lock(List.of(key)).get(key);
    }

    Optional<ShortPosition> lock(Key key) {
        return Optional.ofNullable(lock(List.of(key)).get(key));
    }

    /** Locked until the transaction ends, always in the same order. Locks are taken in this order everywhere: holds, shorts, accounts. */
    Map<Key, ShortPosition> lock(Collection<Key> keys) {
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<Key, ShortPosition> found = new HashMap<>();
        jdbc.sql("SELECT * FROM shorts WHERE (owner, symbol) IN (:keys) ORDER BY owner, symbol FOR UPDATE")
                .param("keys", keys.stream().map(k -> new Object[]{k.owner(), k.symbol()}).toList())
                .query(ShortRepository::row).list().forEach(s -> found.put(new Key(s.owner(), s.symbol()), s));
        return found;
    }

    void save(Collection<ShortPosition> locked) {
        if (locked.isEmpty()) {
            return;
        }
        batches.batchUpdate("UPDATE shorts SET quantity = ?, closing = ?, collateral_paise = ?, version = ? WHERE owner = ? AND symbol = ?",
                locked.stream().map(s -> new Object[]{s.quantity(), s.closing(), s.collateral(), s.version(), s.owner(), s.symbol()}).toList());
    }

    public List<ShortPosition> of(String owner) {
        return jdbc.sql("SELECT * FROM shorts WHERE owner = :owner AND quantity > 0 ORDER BY symbol").param("owner", owner)
                .query(ShortRepository::row).list();
    }

    /** Changes Kafka hasn't heard of. Reads the whole table, which has one small row per trader who ever borrowed. */
    public List<ShortPosition> unpublished() {
        return jdbc.sql("SELECT * FROM shorts WHERE version > published_version LIMIT 500").query(ShortRepository::row).list();
    }

    /** Only up to the version that was sent: if it has changed again meanwhile, the next run sends that too. */
    public void published(List<ShortPosition> sent) {
        batches.batchUpdate("UPDATE shorts SET published_version = ? WHERE owner = ? AND symbol = ? AND published_version < ?",
                sent.stream().map(s -> new Object[]{s.version(), s.owner(), s.symbol(), s.version()}).toList());
    }

    private static ShortPosition row(ResultSet rs, int n) throws SQLException {
        return new ShortPosition(rs.getString("owner"), rs.getString("symbol"), rs.getLong("quantity"),
                rs.getLong("closing"), rs.getLong("collateral_paise"), rs.getLong("version"));
    }
}
