package com.stocks.history;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.AsyncResultSet;
import com.datastax.oss.driver.api.core.cql.BoundStatement;
import com.datastax.oss.driver.api.core.cql.PreparedStatement;
import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.stocks.contracts.FillRecorded;
import com.stocks.contracts.Side;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Reads and writes the history tables. See schema.cql for why they look the way they do.
 *
 * An INSERT in Cassandra is an UPSERT: the same primary key written twice is one row. So a fill that Kafka delivers
 * twice needs no check at all. Compare the ledger, which needs a UNIQUE constraint and a transaction for the same
 * promise: it ADDS to a balance, we only state a fact.
 */
@Repository
public class FillStore {

    /** All trades, whatever the stock. Can't clash with a symbol: those are validated by order-service. */
    static final String ALL = "ALL";
    private static final int MAX_IN_FLIGHT = 256;

    private final CqlSession cql;
    private final PreparedStatement insertFill;
    private final PreparedStatement insertDay;
    private final PreparedStatement selectDays;
    private final PreparedStatement selectFills;

    public FillStore(CqlSession cql, @Value("classpath:schema.cql") Resource schema) throws IOException {
        this.cql = cql;
        createTables(schema.getContentAsString(StandardCharsets.UTF_8));
        // Prepared once, then only the values travel. The driver also learns the partition key from it and sends each
        // request straight to a node that has the data.
        insertFill = prepare("""
                INSERT INTO history.fills
                    (trader, scope, day, fill_id, at, trade_id, order_id, symbol, side, quantity, price_paise)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""");
        insertDay = prepare("INSERT INTO history.trading_days (trader, scope, day) VALUES (?, ?, ?)");
        selectDays = prepare("SELECT day FROM history.trading_days WHERE trader = ? AND scope = ? AND day <= ? LIMIT ?");
        selectFills = prepare("""
                SELECT fill_id, at, trade_id, order_id, symbol, side, quantity, price_paise FROM history.fills
                WHERE trader = ? AND scope = ? AND day = ? AND fill_id < ? LIMIT ?""");
    }

    /**
     * Returns when ALL rows are stored, or throws. Then Kafka delivers the fills again and we overwrite what we had.
     *
     * Not a CQL BATCH: that is for keeping a few rows consistent, not for speed. A batch over many partitions makes one
     * node coordinate all of it. Separate async requests spread the work over the cluster.
     */
    public void save(List<FillRecorded> fills) {
        List<CompletableFuture<AsyncResultSet>> running = new ArrayList<>();
        for (FillRecorded f : fills) {
            LocalDate day = LocalDate.ofInstant(f.at(), ZoneOffset.UTC);
            for (String scope : List.of(ALL, f.symbol())) {
                running.add(run(insertFill.bind(f.trader(), scope, day, f.fillId(), f.at(), f.tradeId(), f.orderId(),
                        f.symbol(), f.side().name(), f.quantity(), f.pricePaise())));
                running.add(run(insertDay.bind(f.trader(), scope, day)));
            }
            if (running.size() >= MAX_IN_FLIGHT) {
                waitFor(running);
            }
        }
        waitFor(running);
    }

    private CompletableFuture<AsyncResultSet> run(BoundStatement statement) {
        return cql.executeAsync(statement).toCompletableFuture();
    }

    private static void waitFor(List<CompletableFuture<AsyncResultSet>> running) {
        CompletableFuture.allOf(running.toArray(CompletableFuture[]::new)).join();
        running.clear();
    }

    /**
     * One page, newest first. KEYSET pagination: "the next 20 older than the last one I have", which costs the same on
     * page 1 and page 1000. OFFSET would read and throw away everything before it; Cassandra doesn't even offer it.
     */
    public Page page(String trader, String scope, Cursor before, int limit) {
        List<FillRecorded> found = new ArrayList<>();
        List<LocalDate> days = cql.execute(selectDays.bind(trader, scope, before.day(), limit + 1))
                .map(row -> row.getLocalDate("day")).all();
        for (LocalDate day : days) {
            long olderThan = day.equals(before.day()) ? before.fillId() : Long.MAX_VALUE;
            int missing = limit + 1 - found.size(); // one more than the page: it tells us whether there is a next one
            cql.execute(selectFills.bind(trader, scope, day, olderThan, missing))
                    .forEach(row -> found.add(toFill(trader, row)));
            if (found.size() > limit) {
                List<FillRecorded> page = List.copyOf(found.subList(0, limit));
                return new Page(page, Cursor.of(page.getLast()).toString());
            }
        }
        return new Page(List.copyOf(found), null);
    }

    private static FillRecorded toFill(String trader, Row row) {
        return new FillRecorded(row.getLong("fill_id"), row.getString("trade_id"), row.getLong("order_id"), trader,
                row.getString("symbol"), Side.valueOf(row.getString("side")), row.getLong("quantity"),
                row.getLong("price_paise"), row.getInstant("at"));
    }

    /** Idempotent = the driver may safely try another node when the first one doesn't answer. */
    private PreparedStatement prepare(String statement) {
        return cql.prepare(SimpleStatement.newInstance(statement).setIdempotent(true));
    }

    /** Good enough for one instance. Several starting at once, or changing tables later, need a migration tool. */
    private void createTables(String schema) {
        for (String statement : schema.replaceAll("--[^\n]*", "").split(";")) {
            if (!statement.isBlank()) {
                cql.execute(statement);
            }
        }
    }

    /** @param next pass it back as `before` to get the following page; null = that was everything */
    public record Page(List<FillRecorded> fills, String next) {
    }

    /** A position in the history: just after this fill. Written as "2026-12-18.1234". */
    public record Cursor(LocalDate day, long fillId) {

        static final Cursor NEWEST = new Cursor(LocalDate.of(9999, 12, 31), Long.MAX_VALUE);

        static Cursor of(FillRecorded f) {
            return new Cursor(LocalDate.ofInstant(f.at(), ZoneOffset.UTC), f.fillId());
        }

        /** @throws IllegalArgumentException if it isn't one of ours */
        static Cursor parse(String text) {
            try {
                int dot = text.indexOf('.');
                return new Cursor(LocalDate.parse(text.substring(0, dot)), Long.parseLong(text.substring(dot + 1)));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("not a page position: " + text);
            }
        }

        @Override
        public String toString() {
            return day + "." + fillId;
        }
    }
}
